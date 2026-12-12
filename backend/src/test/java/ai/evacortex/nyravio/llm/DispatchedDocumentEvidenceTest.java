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
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DispatchedDocumentEvidenceTest {
    @Test
    void validatesSplitMarkersAgainstDispatchedEvidenceAndRejectsEvictedEvidenceOnContinuation() {
        var hit = new VectorSearchResult("chunk", "file", "corpus", 0, "text", null,
                "Docs", "file.txt", 1, null, "version", 10);
        var dropped = new VectorSearchResult("unselected", "other", "corpus", 0, "omitted", null);
        var candidates = DocumentEvidence.tool("tenant", List.of(hit, dropped));
        var offered = new MessageEntry(LlmRole.TOOL, "", "call", null, null, null, candidates);
        var selected = candidates.render(offered, List.of(hit));
        var registry = new DispatchedDocumentEvidence();
        registry.record(request(offered), request(selected));

        var links = mock(DocumentCitationController.class);
        when(links.link("tenant", "user", null, hit)).thenReturn("/verified");
        var events = registry.validateCitations(Flux.just(new StreamEvent.ContentDelta("answer [[evi"),
                new StreamEvent.ContentDelta("dence:chunk]] [[evidence:unselected]] [[evidence:chunk]]")),
                "tenant", new RequestMetadata("user", null, "request"), links).collectList().block();
        assertThat(events).filteredOn(StreamEvent.CitationEvent.class::isInstance).hasSize(1);
        assertThat(events.toString()).contains("/verified").doesNotContain("unselected");

        registry.record(request(selected), request());
        assertThat(registry.exclude(request(offered)).messages()).singleElement().satisfies(message -> {
            assertThat(message.toolCallId()).isEqualTo("call");
            assertThat(message.evidence()).isNull();
        });
    }

    private ChatCompletionRequest request(MessageEntry... messages) {
        return new ChatCompletionRequest("model", List.of(messages), true, null, null, null, null, null,
                null, null, null);
    }
}
