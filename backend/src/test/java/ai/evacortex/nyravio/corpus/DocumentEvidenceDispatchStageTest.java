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
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DocumentEvidenceDispatchStageTest {
    private static final VectorSearchResult AUTOMATIC =
            new VectorSearchResult("a", "file-a", "corpus", 0, "automatic excerpt", null);
    private static final VectorSearchResult TOOL =
            new VectorSearchResult("b", "file-b", "corpus", 0, "tool excerpt", null);
    private final VectorSearchService search = mock(VectorSearchService.class);
    private final KnowledgeRetrievalModeResolver modes = mock(KnowledgeRetrievalModeResolver.class);
    private final DocumentEvidenceDispatchStage stage = new DocumentEvidenceDispatchStage(search, modes);

    @Test
    void bothModeChecksSourcesInOneBatchAndRevocationPreservesToolCallId() {
        when(modes.resolve("tenant", "model", "selected")).thenReturn(KnowledgeRetrievalMode.BOTH,
                KnowledgeRetrievalMode.AUTOMATIC);
        var chunks = List.of(live(AUTOMATIC), live(TOOL));
        when(search.revalidateEvidence("tenant", "user", "project", Set.of("a", "b"))).thenReturn(chunks);
        when(search.revalidateEvidence("tenant", "user", "project", Set.of("a"))).thenReturn(List.of());
        var auto = DocumentEvidence.automatic("tenant", List.of(AUTOMATIC), 500, "%s %s %s");
        var tool = new MessageEntry(LlmRole.TOOL, "status", "call", null, null, null,
                DocumentEvidence.tool("tenant", List.of(TOOL)));
        var request = new ChatCompletionRequest("model", List.of(auto, tool), true, null, null,
                List.of(), null, null, null, new RequestMetadata("user", "project", "request"),
                Map.of(PipelineRequestKeys.RESOLVED_MODEL_ID, "selected"));
        var route = new ProviderRoute(null, "tenant", "request");

        var initial = stage.beforeModelDispatch(request, route);
        verify(modes).resolve("tenant", "model", "selected");
        verify(search).revalidateEvidence("tenant", "user", "project", Set.of("a", "b"));
        assertThat(initial.messages()).extracting(MessageEntry::content)
                .anyMatch(text -> text.contains("automatic excerpt"))
                .anyMatch(text -> text.contains("tool excerpt"));

        var continuation = stage.beforeModelDispatch(initial, route);
        assertThat(continuation.messages()).singleElement().satisfies(message -> {
            assertThat(message.toolCallId()).isEqualTo("call");
            assertThat(message.content()).doesNotContain("tool excerpt");
            assertThat(message.evidence()).isNull();
        });
        verify(search).revalidateEvidence("tenant", "user", "project", Set.of("a"));
    }

    @Test
    void unregisteredModelUsesTheSamePolicyForAutomaticAndToolEvidenceWithContextEngineDisabled() {
        var modelRepository = mock(ai.evacortex.nyravio.model.ModelRepository.class);
        var configs = mock(ai.evacortex.nyravio.admin.AdminConfigRepository.class);
        var config = mock(ai.evacortex.nyravio.admin.AdminConfigEntry.class);
        when(config.getConfigValue()).thenReturn("BOTH");
        when(configs.findByTenantIdAndConfigKey("tenant", KnowledgeRetrievalModeResolver.ADMIN_CONFIG_KEY))
                .thenReturn(java.util.Optional.of(config));
        when(modelRepository.existsByTenantIdAndDeletedFalse("tenant")).thenReturn(false, true);
        var resolver = new KnowledgeRetrievalModeResolver(null, configs, modelRepository,
                new tools.jackson.databind.ObjectMapper());
        var dispatch = new DocumentEvidenceDispatchStage(search, resolver);
        var live = List.of(live(AUTOMATIC), live(TOOL));
        when(search.revalidateEvidence("tenant", "user", null, Set.of("a", "b"))).thenReturn(live);

        var auto = DocumentEvidence.automatic("tenant", List.of(AUTOMATIC), 500, "%s %s %s");
        var tool = new MessageEntry(LlmRole.TOOL, "", "call", null, null, null,
                DocumentEvidence.tool("tenant", List.of(TOOL)));
        var request = new ChatCompletionRequest("provider-model", List.of(auto, tool), true, null, null,
                List.of(), null, null, null, new RequestMetadata("user", null, "request"), Map.of());
        var route = new ProviderRoute(null, "tenant", "request");

        var properties = new ai.evacortex.nyravio.context.ContextEngineProperties(
                false, 128_000, 4096, 20, 5, 0.70, 0.85, 0.95,
                0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ai.evacortex.nyravio.context.ContextAssembler(properties,
                new ai.evacortex.nyravio.context.BudgetPlanner(properties),
                new ai.evacortex.nyravio.context.TelemetryRingBuffer(200, 3_600_000L), List.of(), null);
        var pipeline = new ai.evacortex.nyravio.llm.PromptPipeline(List.of(dispatch,
                new ai.evacortex.nyravio.context.ContextEnginePipelineStage(properties, assembler)));

        var allowed = pipeline.validateFinalRequest(request, route);
        assertThat(allowed.messages()).extracting(MessageEntry::evidence).doesNotContainNull().hasSize(2);
        var unresolved = pipeline.validateFinalRequest(request, route);
        assertThat(unresolved.messages()).singleElement().satisfies(message -> {
            assertThat(message.evidence()).isNull();
            assertThat(message.toolCallId()).isEqualTo("call");
        });
    }

    @Test
    void skipsAnOversizedCandidateAndDeduplicatesOverlappingSourceRanges() {
        var huge = new VectorSearchResult("huge", "other", "corpus", 0, "oversized ".repeat(2000), 1.0);
        var first = new VectorSearchResult("first", "file", "corpus", 0,
                "some small excerpt", 0.9, null, null, null, null, "v1", 0);
        var overlap = new VectorSearchResult("overlap", "file", "corpus", 1,
                "small excerpt continues", 0.8, null, null, null, null, "v1", 5);
        var message = DocumentEvidence.automatic("tenant", List.of(huge, first, overlap), 160, "%s %s %s");
        assertThat(message.evidence().hits()).containsExactly(first);
        assertThat(message.content()).contains("some small excerpt").doesNotContain("oversized");
    }

    private DocumentChunkRepository.LiveChunk live(VectorSearchResult hit) {
        var live = mock(DocumentChunkRepository.LiveChunk.class);
        when(live.getChunkId()).thenReturn(hit.chunkId());
        when(live.getCorpusId()).thenReturn(hit.corpusId());
        when(live.getFileId()).thenReturn(hit.fileId());
        when(live.getTextContent()).thenReturn(hit.textContent());
        when(live.getSourceCodePointOffset()).thenReturn(hit.sourceOffset());
        when(live.getExtractionVersion()).thenReturn(hit.extractionVersion());
        return live;
    }
}
