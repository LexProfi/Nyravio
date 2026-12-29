/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.corpus.DocumentCitationService;
import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.corpus.VectorSearchResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import reactor.core.publisher.Flux;

final class DispatchedDocumentEvidence {
    static final String RESULT_BUDGET_EXHAUSTED = "nyravio.document_result_budget_exhausted";
    static final int MAX_TRACKED_CHUNKS = 512;
    private final Set<String> cited = new HashSet<>();
    private final Map<String, Admission> admissions = new HashMap<>();
    private final Map<String, VectorSearchResult> dispatched = new HashMap<>();
    private boolean admissionClosed;

    private record Admission(String chunkId, int end, boolean excluded) {
        private static final Admission REJECTED = new Admission(null, 0, true);
    }

    ChatCompletionRequest exclude(ChatCompletionRequest request) {
        // Byte rejection carries no candidates into the continuation. Close new admission
        // so that any of those untracked sources cannot be admitted by a later retry.
        if (request.auxiliaryFields() != null && request.auxiliaryFields().containsKey(RESULT_BUDGET_EXHAUSTED)) {
            admissionClosed = true;
        }
        if (!admissionClosed && admissions.isEmpty()) {
            return request;
        }
        return filter(request, (evidence, hit) -> {
            Admission existing = admissions.get(DocumentEvidence.identity(hit));
            return existing == null ? !admissionClosed && admissions.size() < MAX_TRACKED_CHUNKS
                    : !existing.excluded() && existing.chunkId().equals(hit.chunkId());
        });
    }

    ChatCompletionRequest admit(ChatCompletionRequest offered, ChatCompletionRequest selected) {
        Set<String> accepted = new HashSet<>();
        Set<String> markers = new HashSet<>();
        ChatCompletionRequest bounded = filter(selected, (evidence, hit) -> {
            if (!evidence.selected()) {
                return false;
            }
            String identity = DocumentEvidence.identity(hit);
            int end = evidence.admittedEnds().getOrDefault(hit.chunkId(), hit.textContent().length());
            Admission existing = admissions.get(identity);
            if (existing == null && !admissionClosed && admissions.size() < MAX_TRACKED_CHUNKS
                    && !markers.contains(hit.chunkId()) && !dispatched.containsKey(hit.chunkId())) {
                existing = new Admission(hit.chunkId(), end, false);
                admissions.put(identity, existing);
            }
            if (existing == null || existing.excluded() || !existing.chunkId().equals(hit.chunkId())
                    || existing.end() != end) {
                return false;
            }
            return markers.add(hit.chunkId()) && accepted.add(identity);
        });
        admissions.replaceAll((id, admission) -> accepted.contains(id) ? admission : Admission.REJECTED);
        String rejected = offered.auxiliaryFields() == null ? null
                : offered.auxiliaryFields().get(DocumentEvidence.REJECTED_AUX_KEY);
        if (rejected != null) {
            for (String identity : rejected.split(",")) {
                reject(identity, accepted);
            }
        }
        if (offered.messages() != null) {
            for (MessageEntry message : offered.messages()) {
                if (message.evidence() != null) {
                    var evidence = message.evidence();
                    evidence.rejected().forEach(id -> reject(id, accepted));
                    evidence.hits().forEach(hit -> reject(DocumentEvidence.identity(hit), accepted));
                }
            }
        }
        return bounded;
    }

    private void reject(String id, Set<String> accepted) {
        if (!accepted.contains(id) && (admissions.containsKey(id) || admissions.size() < MAX_TRACKED_CHUNKS)) {
            // Never free an admission slot: an untracked candidate rejected at capacity must stay rejected.
            admissions.put(id, Admission.REJECTED);
        }
    }

    void record(ChatCompletionRequest accepted) {
        if (accepted.messages() == null) {
            return;
        }
        for (MessageEntry message : accepted.messages()) {
            if (message.evidence() != null) {
                for (var hit : message.evidence().hits()) {
                    dispatched.computeIfAbsent(hit.chunkId(), id -> new VectorSearchResult(id, hit.fileId(),
                            hit.corpusId(), hit.chunkIndex(), message.evidence().admittedText(hit), hit.similarity(),
                            hit.corpusName(), hit.fileName(), hit.lexicalRank(), hit.fusionScore(),
                            hit.extractionVersion(), hit.sourceOffset()));
                }
            }
        }
    }

    private ChatCompletionRequest filter(ChatCompletionRequest request,
                                        java.util.function.BiPredicate<DocumentEvidence, VectorSearchResult> permit) {
        if (request.messages() == null || request.messages().stream().noneMatch(message -> message.evidence() != null)) {
            return request;
        }
        var messages = new ArrayList<MessageEntry>();
        for (MessageEntry message : request.messages()) {
            var evidence = message.evidence();
            if (evidence == null) {
                messages.add(message);
                continue;
            }
            var allowed = evidence.hits().stream().filter(hit -> permit.test(evidence, hit)).toList();
            if (allowed.size() == evidence.hits().size()) {
                messages.add(message);
            } else if (!evidence.selected() && !allowed.isEmpty()) {
                messages.add(new MessageEntry(message.role(), message.content(), message.toolCallId(),
                        message.toolCalls(), null, message.name(), evidence.withCandidates(allowed)));
            } else {
                MessageEntry retained = evidence.render(message, allowed);
                if (retained != null) {
                    messages.add(retained);
                }
            }
        }
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages),
                request.streaming(), request.samplingParameters(), request.maxOutputTokens(), request.tools(),
                request.responseFormat(), request.thinkingBudget(), request.routingHints(), request.metadata(),
                request.auxiliaryFields());
    }

    Flux<StreamEvent> validateCitations(
            Flux<StreamEvent> stream, String tenant, RequestMetadata metadata,
            DocumentCitationService citations) {
        String prefix = "[[evidence:";
        String citationPath = DocumentCitationService.PATH;
        StringBuilder pending = new StringBuilder();
        return stream.concatMapIterable(event -> {
                    var output = new ArrayList<StreamEvent>();
                    if (!(event instanceof StreamEvent.ContentDelta delta)) {
                        if (event instanceof StreamEvent.FinishEvent && !pending.isEmpty()) {
                            output.add(new StreamEvent.ContentDelta(pending.toString()));
                            pending.setLength(0);
                        }
                        output.add(event);
                        return output;
                    }
                    pending.append(delta.text());
                    StringBuilder plain = new StringBuilder();
                    while (!pending.isEmpty()) {
                        int start = pending.indexOf(prefix);
                        int rawLink = pending.indexOf(citationPath);
                        if (rawLink >= 0 && (start < 0 || rawLink < start)) {
                            plain.append(pending, 0, rawLink).append("/document-source/");
                            pending.delete(0, rawLink + citationPath.length());
                            continue;
                        }
                        if (start < 0) {
                            int tail = Math.min(Math.max(prefix.length(), citationPath.length()) - 1, pending.length());
                            while (tail > 0) {
                                String suffix = pending.substring(pending.length() - tail);
                                if (prefix.startsWith(suffix) || citationPath.startsWith(suffix)) {
                                    break;
                                }
                                tail--;
                            }
                            int end = pending.length() - tail;
                            plain.append(pending, 0, end);
                            pending.delete(0, end);
                            break;
                        }
                        plain.append(pending, 0, start);
                        pending.delete(0, start);
                        int end = pending.indexOf("]]", prefix.length());
                        if (end < 0 && pending.length() <= prefix.length() + 80) {
                            break;
                        }
                        if (end < 0) {
                            plain.append(pending.charAt(0));
                            pending.deleteCharAt(0);
                            continue;
                        }
                        var hit = end <= prefix.length() + 80
                                ? dispatched.get(pending.substring(prefix.length(), end)) : null;
                        pending.delete(0, end + 2);
                        if (hit != null && hit.extractionVersion() != null && hit.sourceOffset() != null
                                && metadata.userId() != null) {
                            String link = citations.link(tenant, metadata.userId(), metadata.projectId(), hit);
                            plain.append("[Document source](").append(link).append(")");
                            if (cited.add(hit.chunkId())) {
                                if (metadata.provenance() != null) metadata.provenance().cite(hit.chunkId());
                                output.add(new StreamEvent.CitationEvent("document", hit.fileName(), link, null));
                            }
                        }
                    }
                    if (!plain.isEmpty()) {
                        output.addFirst(new StreamEvent.ContentDelta(plain.toString()));
                        // The linked delta must never acquire a receipt before its evidence.
                        if (output.size() > 1 && metadata.provenance() != null) {
                            var proof = metadata.provenance().snapshot();
                            if (proof != null) output.addFirst(new StreamEvent.ProvenanceEvent(proof));
                        }
                    }
                    return output;
                }).concatWith(Flux.defer(() -> pending.isEmpty()
                        ? Flux.empty()
                        : Flux.just(new StreamEvent.ContentDelta(pending.toString()))));
    }
}
