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
        registry.record(registry.admit(request(offered), request(selected)));

        var links = mock(DocumentCitationService.class);
        when(links.link("tenant", "user", null, hit)).thenReturn("/verified");
        var events = registry.validateCitations(Flux.just(new StreamEvent.ContentDelta("answer [[evi"),
                new StreamEvent.ContentDelta("dence:chunk]] [[evidence:unselected]] [[evidence:chunk]]")),
                "tenant", new RequestMetadata("user", null, "request"), links).collectList().block();
        assertThat(events).filteredOn(StreamEvent.CitationEvent.class::isInstance).hasSize(1);
        assertThat(events.toString()).contains("/verified").doesNotContain("unselected");

        registry.admit(request(selected), request());
        assertThat(registry.exclude(request(offered)).messages()).singleElement().satisfies(message -> {
            assertThat(message.toolCallId()).isEqualTo("call");
            assertThat(message.evidence()).isNull();
        });
    }

    @Test
    void saturationRejectsNewEvidenceBeforeDispatchAndNeverReusesAnExcludedSlot() {
        var registry = new DispatchedDocumentEvidence();
        int limit = DispatchedDocumentEvidence.MAX_TRACKED_CHUNKS;
        var first = java.util.stream.IntStream.range(0, limit)
                .mapToObj(index -> evidenceMessage("chunk-" + index))
                .toArray(MessageEntry[]::new);
        var overflow = evidenceMessage("overflow");
        var offered = java.util.Arrays.copyOf(first, limit + 1);
        offered[limit] = overflow;

        var accepted = registry.admit(request(offered), request(offered));
        assertThat(accepted.messages().getLast().evidence()).isNull();
        assertThat(accepted.messages().getLast().toolCallId()).isEqualTo("overflow");
        registry.record(accepted);

        var links = mock(DocumentCitationService.class);
        var valid = first[0].evidence().hits().getFirst();
        when(links.link("tenant", "user", null, valid)).thenReturn("/valid");
        var events = registry.validateCitations(Flux.just(new StreamEvent.ContentDelta(
                "[[evidence:chunk-0]] [[evidence:overflow]]")), "tenant",
                new RequestMetadata("user", null, "request"), links).collectList().block();
        assertThat(events).filteredOn(StreamEvent.CitationEvent.class::isInstance).hasSize(1);
        assertThat(events.toString()).contains("/valid").doesNotContain("overflow");

        registry.admit(request(first), request(first[0]));
        var continuation = registry.exclude(request(first[0], first[1], overflow));
        assertThat(continuation.messages()).extracting(MessageEntry::evidence)
                .containsExactly(first[0].evidence(), null, null);
        verify(links).link("tenant", "user", null, valid);
        verifyNoMoreInteractions(links);
    }

    @Test
    void rejectedResultBudgetClosesNewAdmissionAndKeepsAnExistingRange() {
        var registry = new DispatchedDocumentEvidence();
        var prior = evidenceMessage("prior");
        var previous = request(prior);
        registry.record(registry.admit(previous, previous));
        var offer = request(prior, evidenceMessage("untransferred"));
        offer = new ChatCompletionRequest(offer.modelIdentifier(), offer.messages(), true, null, null, null,
                null, null, null, null,
                java.util.Map.of(DispatchedDocumentEvidence.RESULT_BUDGET_EXHAUSTED, "true"));

        var accepted = registry.admit(offer, registry.exclude(offer));
        assertThat(accepted.messages()).extracting(MessageEntry::evidence)
                .containsExactly(prior.evidence(), null);
        assertThat(registry.exclude(request(evidenceMessage("untransferred"))).messages())
                .extracting(MessageEntry::evidence).containsExactly((DocumentEvidence) null);
    }

    @Test
    void continuationCannotWidenAnAlreadyAdmittedChunk() {
        var full = evidenceMessage("same");
        var original = full.evidence();
        var shorter = new DocumentEvidence(original.tenantId(), original.hits(), true, original.rejected(),
                java.util.Map.of("same", 3), original.template(), original.diagnostic());
        var first = new MessageEntry(LlmRole.TOOL, "exc", "same", null, null, null, shorter);
        var registry = new DispatchedDocumentEvidence();
        registry.record(registry.admit(request(first), request(first)));
        assertThat(registry.admit(request(full), request(full)).messages().getFirst().evidence()).isNull();
    }

    private MessageEntry evidenceMessage(String id) {
        var hit = new VectorSearchResult(id, id, "corpus", 0, "excerpt", null,
                "Docs", "file.txt", 1, null, "version", 1);
        var evidence = DocumentEvidence.tool("tenant", List.of(hit));
        var offered = new MessageEntry(LlmRole.TOOL, "", id, null, null, null, evidence);
        return evidence.render(offered, evidence.hits());
    }

    private ChatCompletionRequest request(MessageEntry... messages) {
        return new ChatCompletionRequest("model", List.of(messages), true, null, null, null, null, null,
                null, null, null);
    }
}
