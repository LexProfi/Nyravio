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

import ai.evacortex.nyravio.corpus.DocumentCitationController;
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
    private static final int MAX_TRACKED_CHUNKS = 512;
    private final Set<String> cited = new HashSet<>();
    private final Set<String> excluded = new HashSet<>();
    private final Map<String, Integer> previouslyAdmittedEnds = new HashMap<>();
    private final Map<String, VectorSearchResult> dispatched = new HashMap<>();

    ChatCompletionRequest exclude(ChatCompletionRequest request) {
        if (request.messages() == null || (excluded.isEmpty() && previouslyAdmittedEnds.isEmpty())) {
            return request;
        }
        var messages = new ArrayList<MessageEntry>();
        for (MessageEntry message : request.messages()) {
            var evidence = message.evidence();
            if (evidence == null) {
                messages.add(message);
                continue;
            }
            var allowed = evidence.hits().stream()
                    .filter(hit -> {
                        String identity = DocumentEvidence.identity(hit);
                        Integer admittedEnd = previouslyAdmittedEnds.get(identity);
                        return !excluded.contains(identity)
                                && (admittedEnd != null || excluded.size() < MAX_TRACKED_CHUNKS)
                                && (admittedEnd == null || evidence.admittedText(hit).length() <= admittedEnd);
                    })
                    .toList();
            if (allowed.size() == evidence.hits().size()) {
                messages.add(message);
            } else if (!evidence.selected() && !allowed.isEmpty()) {
                messages.add(new MessageEntry(message.role(), "", message.toolCallId(), message.toolCalls(),
                        null, message.name(), evidence.withCandidates(allowed)));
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

    void record(ChatCompletionRequest offered, ChatCompletionRequest accepted) {
        if (offered.messages() == null || accepted.messages() == null) {
            return;
        }
        Set<String> admitted = new HashSet<>();
        for (MessageEntry message : accepted.messages()) {
            if (message.evidence() != null && message.evidence().selected()) {
                for (var hit : message.evidence().hits()) {
                    String identity = DocumentEvidence.identity(hit);
                    admitted.add(identity);
                    if (dispatched.size() < MAX_TRACKED_CHUNKS) {
                        String text = message.evidence().admittedText(hit);
                        previouslyAdmittedEnds.merge(identity, text.length(), Math::min);
                        dispatched.putIfAbsent(hit.chunkId(), new VectorSearchResult(hit.chunkId(), hit.fileId(),
                                hit.corpusId(), hit.chunkIndex(), text, hit.similarity(), hit.corpusName(), hit.fileName(),
                                hit.lexicalRank(), hit.fusionScore(), hit.extractionVersion(), hit.sourceOffset()));
                    }
                }
            }
        }
        String rejected = offered.auxiliaryFields() == null ? null
                : offered.auxiliaryFields().get(DocumentEvidence.REJECTED_AUX_KEY);
        if (rejected != null) {
            for (String identity : rejected.split(",")) {
                reject(identity, admitted);
            }
        }
        for (MessageEntry message : offered.messages()) {
            if (message.evidence() != null) {
                var evidence = message.evidence();
                evidence.rejected().forEach(id -> reject(id, admitted));
                evidence.hits().forEach(hit -> reject(DocumentEvidence.identity(hit), admitted));
            }
        }
    }

    private void reject(String id, Set<String> admitted) {
        if (!admitted.contains(id) && excluded.size() < MAX_TRACKED_CHUNKS) {
            excluded.add(id);
        }
    }
    Flux<StreamEvent> validateCitations(
            Flux<StreamEvent> stream, String tenant, RequestMetadata metadata,
            DocumentCitationController citations) {
        String prefix = "[[evidence:";
        String citationPath = DocumentCitationController.PATH;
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
                                output.add(new StreamEvent.CitationEvent("document", hit.fileName(), link, null));
                            }
                        }
                    }
                    if (!plain.isEmpty()) {
                        output.addFirst(new StreamEvent.ContentDelta(plain.toString()));
                    }
                    return output;
                }).concatWith(Flux.defer(() -> pending.isEmpty()
                        ? Flux.empty()
                        : Flux.just(new StreamEvent.ContentDelta(pending.toString()))));
    }
}
