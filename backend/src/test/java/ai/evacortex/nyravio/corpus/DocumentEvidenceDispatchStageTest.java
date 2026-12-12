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
                Map.of("nyravio.resolved_model_id", "selected"));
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
