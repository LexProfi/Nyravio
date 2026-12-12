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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.context.AssemblyContext;
import ai.evacortex.nyravio.context.ContentBlock;
import ai.evacortex.nyravio.context.ContentClass;
import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.LlmRole;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RetrievedKnowledgeProviderTest {

    private static final String TENANT = "tenant-1";
    private static final String USER = "user-1";
    private static final String PROJECT = "project-1";
    private static final String MODEL = "gpt-4";
    private static final String QUERY = "What is our deployment process?";

    @Mock private VectorSearchService vectorSearchService;
    @Mock private KnowledgeRetrievalModeResolver modeResolver;

    private KnowledgeRetrievalProperties defaultProps;
    private RetrievedKnowledgeProvider provider;

    @BeforeEach
    void setUp() {
        defaultProps = new KnowledgeRetrievalProperties(
                KnowledgeRetrievalMode.AUTOMATIC, 5, 0.3, 3, 3, null, 0);
        lenient().when(modeResolver.resolve(any(), any(), any()))
                .thenReturn(KnowledgeRetrievalMode.AUTOMATIC);
        lenient().when(vectorSearchService.searchAutomatically(any(), any(), any(), any(), anyInt(),
                org.mockito.ArgumentMatchers.anyBoolean(), any())).thenAnswer(invocation -> {
            var policy = invocation.<java.util.function.Supplier<KnowledgeRetrievalMode>>getArgument(6);
            var mode = policy == null ? null : policy.get();
            return new VectorSearchResponse(List.of(), false, true, 0, mode == null
                    ? VectorSearchResponse.SearchStatus.UNAVAILABLE : VectorSearchResponse.SearchStatus.DISABLED,
                    mode == null ? "policy_unavailable" : "policy_disabled");
        });
        provider = new RetrievedKnowledgeProvider(
                vectorSearchService, defaultProps, modeResolver);
    }

    @Test
    void targetClass_isRetrievedKnowledge() {
        assertThat(provider.targetClass())
                .isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE);
    }

    @Test
    void skipWhenPolicyIsUnavailable() {

        when(modeResolver.resolve(any(), any(), any())).thenReturn(null);
        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("retrieval policy unavailable");
    }

    @Test
    void skipWhenModeIsOff() {
        when(modeResolver.resolve(eq(TENANT), eq(MODEL), isNull()))
                .thenReturn(KnowledgeRetrievalMode.OFF);

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("retrieval disabled");
    }

    @Test
    void skipWhenModeIsTool() {
        when(modeResolver.resolve(eq(TENANT), eq(MODEL), isNull()))
                .thenReturn(KnowledgeRetrievalMode.TOOL);

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("retrieval disabled");
    }

    @Test
    void skipWhenNoUserId() {

        AssemblyContext ctx = new AssemblyContext(
                TENANT, null, null, "corr", MODEL, 8192, 1024, "chat",
                QUERY);

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("retrieval disabled or no query");
    }

    @Test
    void skipWhenNoQuery() {

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", MODEL, 8192, 1024, "chat",
                null);

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("retrieval disabled or no query");
    }

    @Test
    void skipWhenBlankQuery() {

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", MODEL, 8192, 1024, "chat",
                "   ");

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("retrieval disabled or no query");
    }

    @Test
    void skipWhenNoCorporaInScope() {

        when(vectorSearchService.searchAutomatically(eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5),
                org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(), false, true, 0,
                        VectorSearchResponse.SearchStatus.DISABLED));
        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("no collections in scope");
    }

    @Test
    void provideReturnsChunksWithAttribution() {
        Corpus corpus = createCorpus("Engineering Wiki");
        String corpusId = corpus.getId();
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(
                        new VectorSearchResult("chunk-1", "doc-42", corpusId,
                                0, "Deploy with kubectl apply", 0.85, corpus.getName(), "doc-42")),
                        false, true, 5));

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.contentClass())
                .isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE);
        assertThat(block.itemCount()).isEqualTo(1);
        assertThat(block.confidence()).isEqualTo(0.85);

        assertThat(block.messages()).hasSize(2);
        assertThat(block.messages().get(0).role()).isEqualTo(LlmRole.DEVELOPER);
        assertThat(block.messages().get(1).role()).isEqualTo(LlmRole.USER);

        String instruction = block.messages().get(0).content();
        assertThat(instruction).contains(
                RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_GUIDANCE);
        assertThat(instruction).doesNotContain("Engineering Wiki");

        String chunks = block.messages().get(1).content();
        assertThat(chunks).contains(RetrievedKnowledgeProvider.RETRIEVAL_BOUNDARY_PREFIX);
        assertThat(chunks).contains(RetrievedKnowledgeProvider.RETRIEVAL_BEGIN);
        assertThat(chunks).contains(RetrievedKnowledgeProvider.RETRIEVAL_END);
        assertThat(chunks).contains("Engineering Wiki");
        assertThat(chunks).contains("From \"Engineering Wiki\" [doc-42]:");
        assertThat(chunks).contains("Deploy with kubectl apply");
    }

    @Test
    void provideWithMultipleCorpora_mergedResults() {
        Corpus wiki = createCorpus("Engineering Wiki");
        Corpus policies = createCorpus("Company Policies");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(
                        new VectorSearchResult("ch1", "d1", wiki.getId(),
                                0, "Wiki content", 0.9, wiki.getName(), "d1"),
                        new VectorSearchResult("ch2", "d2", policies.getId(),
                                0, "Policy content", 0.7, policies.getName(), "d2")),
                        false, true, 5));

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isEqualTo(2);

        String instruction = block.messages().get(0).content();
        assertThat(instruction).doesNotContain("Engineering Wiki");
        assertThat(instruction).doesNotContain("Company Policies");

        String userContent = block.messages().get(1).content();
        assertThat(userContent).contains("Engineering Wiki");
        assertThat(userContent).contains("Company Policies");
    }

    @Test
    void provideWithNoResults_includesGuidanceAndCorpusListing() {
        Corpus corpus = createCorpus("Wiki");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(
                        List.of(), false, true, 5, VectorSearchResponse.SearchStatus.OK, null,
                                java.util.Map.of(corpus.getId(), corpus.getName())));

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.messages()).hasSize(2);
        assertThat(block.messages().get(0).role()).isEqualTo(LlmRole.DEVELOPER);
        assertThat(block.messages().get(0).content())
                .contains(RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_GUIDANCE);
        assertThat(block.messages().get(1).role()).isEqualTo(LlmRole.USER);
        assertThat(block.messages().get(1).content()).contains("Wiki");
    }

    @Test
    void projectScope_passesProjectIdToSearch() {
        Corpus corpus = createCorpus("Project Docs");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), eq(PROJECT), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(
                        new VectorSearchResult("ch1", "d1", "c1",
                                0, "Project doc", 0.8)),
                        false, true, 5));

        ContentBlock block = provider.provide(projectContext(), 5000);

        assertThat(block.included()).isTrue();
        verify(vectorSearchService).searchAutomatically(
                eq(TENANT), eq(USER), eq(PROJECT), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void bothMode_includesPreRetrieval() {
        Corpus corpus = createCorpus("Docs");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(
                        new VectorSearchResult("ch1", "d1", "c1",
                                0, "Content", 0.8)),
                        false, true, 5));

        ContentBlock block = provider.provide(globalContext(), 5000);
        assertThat(block.included()).isTrue();
    }



    @Test
    void formatChunksWithAttribution_defaultTemplate() {
        var results = List.of(
                new VectorSearchResult("ch1", "doc-1", "c1",
                        0, "Chunk text here", 0.9));
        var names = java.util.Map.of("c1", "My Collection");

        String formatted = provider.formatChunksWithAttribution(results, names);

        assertThat(formatted).contains(
                "From \"My Collection\" [doc-1]: Chunk text here");
    }

    @Test
    void formatChunksWithAttribution_unknownCorpus_usesCorpusId() {
        var results = List.of(
                new VectorSearchResult("ch1", "doc-1", "unknown-corpus",
                        0, "Text", 0.8));
        var names = java.util.Map.<String, String>of();

        String formatted = provider.formatChunksWithAttribution(results, names);
        assertThat(formatted).contains("unknown-corpus");
    }

    @Test
    void formatSpecifiersInRetrievedContentArePassedVerbatim() {
        var results = List.of(
                new VectorSearchResult("ch1", "doc-%d", "c1",
                        0, "100%s of revenue came from %n clients", 0.9));
        var names = java.util.Map.of("c1", "Report %1$s");

        String formatted = provider.formatChunksWithAttribution(results, names);

        assertThat(formatted).contains("Report %1$s");
        assertThat(formatted).contains("100%s of revenue came from %n clients");
        assertThat(formatted).contains("doc-%d");
    }

    @Test
    void budgetTrimming_reducesChunksWhenOverBudget() {
        Corpus corpus = createCorpus("Docs");

        String longText = "Very detailed technical documentation content. ".repeat(50);
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(
                        new VectorSearchResult("ch1", "d1", "c1", 0,
                                longText, 0.9),
                        new VectorSearchResult("ch2", "d2", "c1", 1,
                                longText, 0.8),
                        new VectorSearchResult("ch3", "d3", "c1", 2,
                                longText, 0.7)),
                        false, true, 5));

        ContentBlock block = provider.provide(globalContext(), 200);

        assertThat(block.included()).isTrue();
        assertThat(block.messages()).isNotEmpty();
        assertThat(block.messages().get(0).content())
                .contains(RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_GUIDANCE);
    }


    @Test
    void singleOversizedRetrievalResultIsBoundedByBudget() {
        Corpus corpus = createCorpus("Docs");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(List.of(new VectorSearchResult(
                        "only", "document", corpus.getId(), 0,
                        "This is a relevant fact. ".repeat(1000), 0.92)),
                        false, true, 5));

        int budget = 300;
        ContentBlock block = provider.provide(globalContext(), budget);

        assertThat(block.included()).isTrue();
        assertThat(TokenEstimator.estimate(block.messages()))
                .isLessThanOrEqualTo(budget);
        assertThat(block.messages()).hasSizeGreaterThan(1);
        assertThat(block.messages().getLast().content())
                .contains("This is a relevant fact");
    }

    @Test
    void noRetrievalInstructionIsEmittedWhenBudgetIsTooSmall() {
        Corpus corpus = createCorpus("Long Collection Name");
        when(vectorSearchService.searchAutomatically(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), eq(5), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new VectorSearchResponse(
                        List.of(), false, true, 5));

        ContentBlock block = provider.provide(globalContext(), 1);

        assertThat(block.included()).isFalse();
        assertThat(block.messages()).isEmpty();
        assertThat(block.tokenCount()).isZero();
    }

    private AssemblyContext globalContext() {
        return new AssemblyContext(
                TENANT, USER, null, "corr", MODEL,
                8192, 1024, "chat", QUERY);
    }

    private AssemblyContext projectContext() {
        return new AssemblyContext(
                TENANT, USER, PROJECT, "corr", MODEL,
                8192, 1024, "chat", QUERY);
    }

    private Corpus createCorpus(String name) {
        return new Corpus(TENANT, USER, null,
                name, null, CorpusScope.TENANT_SHARED);
    }
}
