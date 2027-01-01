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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.corpus.VectorSearchResult;
import ai.evacortex.nyravio.websearch.WebSearchResult;
import ai.evacortex.nyravio.chat.ChatTurnRequestRepository.RecordedAction;
import ai.evacortex.nyravio.llm.ResponseProvenance.*;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ResponseProvenanceTest {
    @Test
    void distinguishesObservedOffsetsFromRecoveredOutcomes() {
        record Row(String getCallId, String getOperation, String getState, String getChange) implements RecordedAction {}
        var ledger=List.<RecordedAction>of(new Row("missing","Lab::add_note","SUCCEEDED",null),new Row("uncertain","Lab::add_note","UNKNOWN",null));
         var e=new PartialEvidence();
         var refs=new References(null,List.of(),List.of(),List.of());
         var a=new Activity("external","completed",1,1L,0);
         e.checkpoint(new Snapshot(new Summary(List.of(),List.of(),List.of(a),false),refs,Map.of("early",0)),1);
         var data=e.checkpoint(new Snapshot(new Summary(List.of(),List.of(),List.of(a,a),false),refs,Map.of("early",0,"late",1)),5);
        var result = new ObjectMapper().readTree(PartialEvidence.forPrefix(data, 5, ledger)).get("provenance").get("activity");
        assertThat(result.get(0).get("position").asString()).isEqualTo("WITHIN");
        assertThat(result.get(1).get("position").asString()).isEqualTo("AFTER");
        assertThat(result.get(2).get("position").asString()).isEqualTo("UNKNOWN");
        assertThat(result.get(2).get("outcome").asString()).isEqualTo("completed");
        assertThat(result.get(3).get("outcome").asString()).isEqualTo("unknown");
        assertThat(PartialEvidence.forPrefix(null, 5, ledger)).contains("\"position\":\"UNKNOWN\"");
    }

    @Test
    void inheritedDependenciesRestrictFurtherReuseWithoutInventingDirectCitations() {
        var doc = new ResponseProvenance.Document("chunk", "edition", 4, List.of(1), true);
        var prior = new MessageEntry(LlmRole.ASSISTANT, "text", null, null).withDependencies(List.of(doc));
        trace.accepted(request(prior, prior), 0);
        var snapshot = trace.snapshot();
        assertThat(snapshot.references().documents()).isEmpty();
        var stored = ResponseProvenance.store(null, snapshot);
        assertThat(ResponseProvenance.dependencies(stored, null)).containsExactly(
                new ResponseProvenance.Document("chunk", "edition", 4, List.of(), false));
        assertThat(new ObjectMapper().writeValueAsString(prior)).doesNotContain("chunk", "edition");
    }

    private final ResponseProvenance trace = new ResponseProvenance();

    private ChatCompletionRequest request(MessageEntry... messages) {
        return new ChatCompletionRequest("model", List.of(messages), true, null, null, null, null, null,
                null, null, null);
    }

    private MessageEntry document(String id) {
        var hit = new VectorSearchResult(id, id, "corpus", 0, "excerpt", null,
                "Docs", "private.txt", 1, null, "version", 1);
        var evidence = DocumentEvidence.tool("tenant", List.of(hit));
        var offered = new MessageEntry(LlmRole.TOOL, "", id, null, null, null, evidence);
        return evidence.render(offered, evidence.hits());
    }

    private List<WebSearchResult> results(String domain) {
        return java.util.stream.IntStream.rangeClosed(1, 3).mapToObj(i ->
                new WebSearchResult("Page " + i, "https://" + domain + ".example/" + i, "snippet")).toList();
    }

    @Test
    void pipelineAndParallelToolsShareOneNumberSpaceAndOnlyAdmitDeliveredResults() {
        String first = trace.format(null, results("first"));
        var second = CompletableFuture.supplyAsync(() -> trace.format("b", results("second")));
        var repeat = CompletableFuture.supplyAsync(() -> trace.format("a", results("first")));
        assertThat(repeat.join()).isEqualTo(first);
        assertThat(second.join()).contains("[4] Page 1", "[6] Page 3");
        var pipeline = new MessageEntry(LlmRole.USER, first, null, null, null, "nyravio.web_search");
        trace.accepted(request(pipeline), 3);
        trace.accepted(request(pipeline, new MessageEntry(LlmRole.TOOL, second.join().split("\n\n")[0], "b", null)), 1);
        var summary = trace.snapshot().summary();
        assertThat(summary.web()).hasSize(6);
        assertThat(summary.rounds().getFirst().web()).containsExactly(1, 2, 3);
        assertThat(summary.rounds().getLast().web()).containsExactly(1, 2, 3, 4);
        assertThat(summary.rounds().getLast().memory()).isOne();
        assertThat(new ResponseProvenance().format("a", results("second"))).startsWith("[1]");
    }

    @Test
    void threeDocumentsOneCitationAndDifferentFinalAdmissionRemainSeparate() {
        trace.accepted(request(document("first"), document("second"), document("third")), 0);
        trace.accepted(request(document("third")), 0);
        trace.cite("first");
        trace.cite("absent");
        var snapshot = trace.snapshot();
        assertThat(snapshot.references().documents()).hasSize(3)
                .filteredOn(ResponseProvenance.Document::cited).extracting(ResponseProvenance.Document::chunk)
                .containsExactly("first");
        assertThat(snapshot.references().documents().getLast().rounds()).containsExactly(1, 2);
        assertThat(snapshot.summary().rounds().getLast().documents()).isOne();
        String metadata = ResponseProvenance.store(null, snapshot);
        assertThat(metadata).doesNotContain("private.txt", "excerpt");
        assertThat(ai.evacortex.nyravio.chat.MessageResponse.ownerMetadata(metadata)).contains("provenance").doesNotContain("first", "version");
        var wire = new SseEventSerializer(new ObjectMapper()).serialize(
                new StreamEvent.ProvenanceEvent(snapshot), "id", "model", 1);
        assertThat(wire).contains("provenance").doesNotContain("references", "first", "third");
    }

    @Test
    void keepsDispatchOutcomesWithoutPrivateResultsOrSyntheticDurations() {
        trace.tool(new ToolCallResult.Denied("id", "read_skill", "Tool execution was rejected by user"), 0, true);
        trace.tool(new ToolCallResult.Denied("id", "read_skill", "Tool execution was cancelled"), 0, true);
        trace.tool(new ToolCallResult.Failure("id", "private::server", "UNKNOWN: secret"), System.nanoTime(), false);
        trace.tool(new ToolCallResult.Success("id", "read_skill", "private content"), System.nanoTime(), false);
        var activity = trace.snapshot().summary().activity();
        assertThat(activity).extracting(ResponseProvenance.Activity::outcome)
                .containsExactly("declined", "cancelled", "unknown", "completed");
        assertThat(activity.getFirst().durationMs()).isNull();
        assertThat(activity.getLast().durationMs()).isNotNegative();
        assertThat(activity.toString()).doesNotContain("private", "secret");
    }

    @Test
    void excludedWorkspaceMatchesNeverBecomeContext() {
        trace.workspace(java.util.Map.of("excluded", 1));
        assertThat(trace.snapshot()).isNull();
        trace.activity("search_conversations", "completed", 7L, 1);
        trace.accepted(request(document("file")), 0);
        assertThat(trace.snapshot().references().conversations()).isEmpty();
    }

    @Test
    void boundedRoundsKeepOnlyValidMembershipAndSuppressIdenticalEvents() {
        var filter = ResponseProvenance.changedSummary();
        trace.activity("personal::Library::read_notes", "completed", 3L, 0);
        for (int i = 1; i <= 35; i++) trace.accepted(request(document("file")), 0);
        var snapshot = trace.snapshot();
        assertThat(snapshot.summary().limited()).isTrue();
        assertThat(snapshot.summary().activity().getFirst().operation()).isEqualTo("server:Library");
        var rounds = snapshot.summary().rounds().stream().map(ResponseProvenance.Round::number).toList();
        assertThat(rounds).hasSize(32).endsWith(31, 35);
        assertThat(snapshot.references().documents().getFirst().rounds()).isEqualTo(rounds);
        assertThat(filter.test(new StreamEvent.ProvenanceEvent(snapshot))).isTrue();
        assertThat(filter.test(new StreamEvent.ProvenanceEvent(trace.snapshot()))).isFalse();
        trace.cite("file");
        var updated = trace.snapshot();
        assertThat(updated.references().documents().getFirst().cited()).isTrue();
        assertThat(snapshot.references().documents().getFirst().cited()).isFalse();
        assertThat(filter.test(new StreamEvent.ProvenanceEvent(updated))).isFalse();
        trace.activity("read_skill", "completed", 20L, 0);
        assertThat(filter.test(new StreamEvent.ProvenanceEvent(trace.snapshot()))).isTrue();
    }

    @Test
    void earlierReceiptsExcludeSubsequentCitationsEvenWithNoInterveningText() {
        var prefix = new PartialReceipt(new byte[32], 0);
        trace.accepted(request(document("x")), 0);
        prefix.checkpoint(trace.snapshot());
        String text = "👋 **Résumé**\n";
        prefix.append(text);
        trace.accepted(request(document("x"), document("y")), 4);
        prefix.checkpoint(trace.snapshot());
        trace.cite("x");
        trace.cite("x");
        String proof = prefix.checkpoint(trace.snapshot());
        var before = PartialEvidence.forPrefix(proof, text.length(), List.of());
        assertThat(ResponseProvenance.references(before).documents()).singleElement().satisfies(doc -> {
            assertThat(doc.cited()).isFalse();
            assertThat(doc.rounds()).containsExactly(1);
        });
        var after = PartialEvidence.forPrefix(proof, text.length() + 12, List.of());
        assertThat(ResponseProvenance.references(after).documents()).hasSize(2)
                .filteredOn(ResponseProvenance.Document::cited).hasSize(1);
    }

    @Test
    void successfulToolProtocolDoesNotImplyMemoryWasChanged() {
        trace.tool(new ToolCallResult.Success("a", "remember", "no_change"), System.nanoTime(), false);
        trace.tool(new ToolCallResult.Success("b", "forget", "needs_clarification"), System.nanoTime(), false);
        trace.tool(new ToolCallResult.SideEffectAck("c", "remember"), System.nanoTime(), false);
        assertThat(trace.snapshot().summary().activity()).extracting(ResponseProvenance.Activity::outcome)
                .containsExactly("unchanged", "unchanged", "unknown");
    }

    @Test
    void omittedRoundsPreserveReuseRestrictionsOnlyForAlreadyDeliveredText() {
        var prefix = new PartialReceipt(new byte[32], 0);
        String proof = null;
        for (int i = 1; i <= 35; i++) {
            trace.accepted(request(document("source-" + i)), 0);
            proof = prefix.checkpoint(trace.snapshot());
            prefix.append("a");
        }
        var saved = PartialEvidence.forPrefix(proof, 32, List.of());
        assertThat(saved).contains("\"limited\":true").doesNotContain("source-33", "source-34", "source-35");
        assertThat(ResponseProvenance.dependencies(saved, null)).hasSize(32);
        assertThat(ResponseProvenance.references(saved).inherited()).singleElement()
                .extracting(ResponseProvenance.Document::chunk).isEqualTo("source-32");
    }

    @Test
    void contextBudgetDoesNotImplyLostHistoryOrSupplyExcludedHits() {
        var hits = java.util.stream.IntStream.range(0, 8).mapToObj(i ->
                new WebSearchResult("Ice", "https://station.example/" + i, "x".repeat(1500))).toList();
        var text = trace.format("call", hits);
        assertThat(text).hasSizeLessThanOrEqualTo(8192);
        trace.accepted(request(new MessageEntry(LlmRole.TOOL, text, "call", null)), 0);
        var summary = trace.snapshot().summary();
        assertThat(summary.web()).hasSize(5);
        assertThat(summary.rounds().getFirst().web()).containsExactly(1, 2, 3, 4, 5);
        assertThat(summary.limited()).isFalse();
    }

    @Test
    void differentFragmentsRetainTheirOwnCitationsAndRequireDelivery() {
        var a = new WebSearchResult("First", "https://example.org/", "before");
        var b = new WebSearchResult("Second", a.url(), "after");
        String first = trace.format("a", List.of(a));
        trace.accepted(request(new MessageEntry(LlmRole.TOOL, first, "a", null)), 0);
        var early = trace.snapshot().summary();
        String second = trace.format("b", List.of(b, a, b));
        assertThat(second).startsWith("[2] Second").containsOnlyOnce("after").endsWith(first);
        trace.accepted(request(new MessageEntry(LlmRole.TOOL, second.split("\n\n")[0], "b", null)), 0);
        assertThat(early.web()).extracting(ResponseProvenance.Web::content).containsExactly("before");
        assertThat(trace.snapshot().summary().rounds().getLast().web()).containsExactly(2);
        trace.accepted(request(new MessageEntry(LlmRole.TOOL, second.substring(0, second.indexOf("after")), "b", null)), 0);
        assertThat(trace.snapshot().summary().rounds().getLast().web()).isEmpty();
    }

    @Test
    void skippedBlocksLeaveSpaceForLaterRoundsAndExhaustionIsLocal() {
        for (int round = 0; round < 8; round++) {
            int offset = round * 20;
            var hits = java.util.stream.IntStream.range(offset, offset + 20).mapToObj(i ->
                    new WebSearchResult("Ice", "https://station.example/" + i, "x".repeat(1500))).toList();
            var text = trace.format("call" + round, hits);
            assertThat(text).startsWith("[" + (1 + round * 5) + "]").hasSizeLessThanOrEqualTo(8192);
            trace.accepted(request(new MessageEntry(LlmRole.TOOL, text, "call" + round, null)), 0);
            assertThat(trace.snapshot().summary().rounds().getLast().web()).hasSize(5);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trace.format("last", results("extra")))
                .isInstanceOfSatisfying(ai.evacortex.nyravio.websearch.SearchFailure.class,
                        f -> assertThat(f.kind().name()).isEqualTo("SOURCE_LIMIT"));
    }
}
