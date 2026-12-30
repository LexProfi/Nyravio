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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
final class DocumentEvidenceDispatchStage implements PipelineStage {
    private static final Logger log = LoggerFactory.getLogger(DocumentEvidenceDispatchStage.class);
    private static final int TOOL_EVIDENCE_BUDGET = 1_000;
    private static final int MAX_DISPATCH_CANDIDATES = 256;

    private final VectorSearchService search;
    private final KnowledgeRetrievalModeResolver modeResolver;

    DocumentEvidenceDispatchStage(VectorSearchService search, KnowledgeRetrievalModeResolver modeResolver) {
        this.search = search;
        this.modeResolver = modeResolver;
    }

    @Override
    public int priority() {
        return 89;
    }

    @Override
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        return request;
    }

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
        if (request.messages() == null || request.messages().stream().noneMatch(m -> m.evidence() != null || !m.dependencies().isEmpty())) {
            return request;
        }
        String tenantId = route.tenantId();
        var metadata = request.metadata();
        KnowledgeRetrievalMode mode = KnowledgeRetrievalMode.OFF;
        Map<String, DocumentChunkRepository.LiveChunk> live = Map.of();
        try {
            String modelId = request.auxiliaryFields() == null ? null
                    : request.auxiliaryFields().get(PipelineRequestKeys.RESOLVED_MODEL_ID);
            if (metadata != null && metadata.userId() != null) {
                mode = modeResolver.resolve(tenantId, request.modelIdentifier(), modelId);
                Set<String> ids = new HashSet<>();
                var derived = new HashSet<String>();
                for (MessageEntry message : request.messages()) {
                    for (var ref : message.dependencies()) {
                        derived.add(ref.chunk());
                        if (derived.size() > 512) throw new IllegalStateException("Too many document dependencies");
                    }
                    var evidence = message.evidence();
                    if (evidence != null && tenantId.equals(evidence.tenantId()) && permits(mode, message)) {
                        for (var hit : evidence.hits()) {
                            if (ids.size() < MAX_DISPATCH_CANDIDATES) {
                                ids.add(hit.chunkId());
                            }
                        }
                    }
                }
                ids.addAll(derived);
                live = search.revalidateEvidence(tenantId, metadata.userId(), metadata.projectId(), ids)
                        .stream().collect(Collectors.toMap(DocumentChunkRepository.LiveChunk::getChunkId,
                                Function.identity()));
            }
        } catch (RuntimeException ex) {
            log.warn("Document evidence authorization failed", ex);
        }

        List<MessageEntry> messages = new ArrayList<>(request.messages().size());
        List<VectorSearchResult> admitted = new ArrayList<>();
        for (MessageEntry message : request.messages()) {
            var evidence = message.evidence();
            if (!message.dependencies().isEmpty() && !authorized(message, live)) {
                if (message.role() == LlmRole.TOOL || message.toolCalls() != null) {
                    throw new IllegalStateException("Workspace context changed during generation");
                }
                if (message.role() == LlmRole.ASSISTANT) {
                    messages.add(new MessageEntry(LlmRole.ASSISTANT, "[Previous assistant output unavailable]", null, null));
                }
                continue;
            }
            if (evidence == null) {
                messages.add(message);
                continue;
            }
            List<VectorSearchResult> allowed = new ArrayList<>();
            if (tenantId.equals(evidence.tenantId()) && permits(mode, message)) {
                for (var hit : evidence.hits()) {
                    var chunk = live.get(hit.chunkId());
                    if (chunk != null && hit.corpusId().equals(chunk.getCorpusId())
                            && hit.fileId().equals(chunk.getFileId())
                            && java.util.Objects.equals(hit.extractionVersion(), chunk.getExtractionVersion())
                            && java.util.Objects.equals(hit.sourceOffset(), chunk.getSourceCodePointOffset())
                            && hit.textContent().equals(chunk.getTextContent())
                            && admitted.stream().noneMatch(prior -> prior.chunkId().equals(hit.chunkId())
                                    || DocumentEvidence.overlaps(prior, hit))) {
                        allowed.add(hit);
                    }
                }
            }
            MessageEntry retained = evidence.selected() ? evidence.render(message, allowed)
                    : evidence.withCandidates(allowed).select(message, TOOL_EVIDENCE_BUDGET);
            if (retained != null) {
                messages.add(retained);
                if (retained.evidence() != null) {
                    admitted.addAll(retained.evidence().hits());
                }
            }
        }
        if (messages.stream().noneMatch(message -> message.role() != LlmRole.TOOL && message.evidence() != null)) {
            messages.removeIf(message -> RetrievedKnowledgeProvider.RETRIEVAL_GUIDANCE_BLOCK_NAME.equals(message.name()));
        }
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), request.tools(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    private static boolean authorized(MessageEntry message, Map<String, DocumentChunkRepository.LiveChunk> live) {
        return message.dependencies().stream().allMatch(ref -> DocumentCitationService.valid(live.get(ref.chunk()), ref));
    }

    private boolean permits(KnowledgeRetrievalMode mode, MessageEntry message) {
        return mode == KnowledgeRetrievalMode.BOTH
                || (message.role() == LlmRole.TOOL ? mode == KnowledgeRetrievalMode.TOOL
                        : mode == KnowledgeRetrievalMode.AUTOMATIC);
    }
}
