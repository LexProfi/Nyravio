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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.context.AssemblyContext;
import ai.evacortex.nyravio.context.ContentBlock;
import ai.evacortex.nyravio.context.ContentClass;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class RetrievedKnowledgeProviderTest {

    private static final String TENANT = "tenant-1";
    private static final String USER = "user-1";
    private static final String PROJECT = "project-1";
    private static final String MODEL = "gpt-4";
    private static final String QUERY = "What is our deployment process?";

    @Mock private VectorSearchService vectorSearchService;
    @Mock private AdminConfigRepository adminConfigRepository;
    @Mock private ModelRepository modelRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private KnowledgeRetrievalProperties defaultProps;
    private RetrievedKnowledgeProvider provider;

    @BeforeEach
    void setUp() {
        defaultProps = new KnowledgeRetrievalProperties(
                KnowledgeRetrievalMode.AUTOMATIC, 5, 0.3, 3, 3, null);
        provider = new RetrievedKnowledgeProvider(
                vectorSearchService, defaultProps, adminConfigRepository,
                modelRepository, objectMapper);
    }

    @Test
    void targetClass_isRetrievedKnowledge() {
        assertThat(provider.targetClass())
                .isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE);
    }

    // --- Skip conditions (spec §3.3) ---

    @Test
    void skipWhenEmbeddingNotConfigured() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(false);

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("embedding adapter not configured");
    }

    @Test
    void skipWhenModeIsOff() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        setupTenantMode("OFF");

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("mode is OFF");
    }

    @Test
    void skipWhenModeIsTool() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        setupTenantMode("TOOL");

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("mode is TOOL (no pre-retrieval)");
    }

    @Test
    void skipWhenNoUserId() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);

        AssemblyContext ctx = new AssemblyContext(
                TENANT, null, null, "corr", MODEL, 8192, 1024, "chat",
                QUERY);

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("no user identity");
    }

    @Test
    void skipWhenNoQuery() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", MODEL, 8192, 1024, "chat",
                null);

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("empty query");
    }

    @Test
    void skipWhenBlankQuery() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);

        AssemblyContext ctx = new AssemblyContext(
                TENANT, USER, null, "corr", MODEL, 8192, 1024, "chat",
                "   ");

        ContentBlock block = provider.provide(ctx, 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason()).isEqualTo("empty query");
    }

    @Test
    void skipWhenNoCorporaInScope() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of());

        ContentBlock block = provider.provide(globalContext(), 1000);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("no collections in scope");
    }

    // --- Mode resolution (spec §3.2) ---

    @Test
    void modeResolution_perModelExplicitWins() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"knowledgeRetrievalMode\":\"BOTH\"}");
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.of(model));

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.BOTH);
    }

    @Test
    void modeResolution_perModelDisableWins() {
        RegisteredModel model = createModelWithCapabilities(
                "{\"retrievalDisabled\":true}");
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.of(model));

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.OFF);
    }

    @Test
    void modeResolution_perTenantConfig() {
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.empty());
        setupTenantMode("BOTH");

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.BOTH);
    }

    @Test
    void modeResolution_tenantConfigJsonFormat() {
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.empty());
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY);
        entry.setConfigValue("{\"mode\":\"tool\"}");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.TOOL);
    }

    @Test
    void modeResolution_defaultWhenNoOverride() {
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.empty());
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.empty());

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    @Test
    void modeResolution_invalidModeIgnored() {
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT, MODEL))
                .thenReturn(Optional.empty());
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY);
        entry.setConfigValue("NONEXISTENT_MODE");
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));

        KnowledgeRetrievalMode mode = provider.resolveMode(TENANT, MODEL);
        assertThat(mode).isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
    }

    // --- Successful retrieval ---

    @Test
    void provideReturnsChunksWithAttribution() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        Corpus corpus = createCorpus("Engineering Wiki");
        String corpusId = corpus.getId();
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of(corpus));
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of(
                        new VectorSearchResult("chunk-1", "doc-42", corpusId,
                                0, "Deploy with kubectl apply", 0.85)));

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.contentClass())
                .isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE);
        assertThat(block.itemCount()).isEqualTo(1);
        assertThat(block.confidence()).isEqualTo(0.85);

        // Should have 2 messages: knowledge-sources instruction + chunks
        assertThat(block.messages()).hasSize(2);
        assertThat(block.messages().get(0).role()).isEqualTo(LlmRole.SYSTEM);
        assertThat(block.messages().get(1).role()).isEqualTo(LlmRole.SYSTEM);

        // Verify knowledge-sources instruction
        String instruction = block.messages().get(0).content();
        assertThat(instruction).contains("Engineering Wiki");
        assertThat(instruction).contains(
                RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_HEADER);
        assertThat(instruction).contains(
                RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_GUIDANCE);

        // Verify attribution format
        String chunks = block.messages().get(1).content();
        assertThat(chunks).contains("From \"Engineering Wiki\" [doc-42]:");
        assertThat(chunks).contains("Deploy with kubectl apply");
    }

    @Test
    void provideWithMultipleCorpora_mergedResults() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        Corpus wiki = createCorpus("Engineering Wiki");
        Corpus policies = createCorpus("Company Policies");
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of(wiki, policies));
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of(
                        new VectorSearchResult("ch1", "d1", wiki.getId(),
                                0, "Wiki content", 0.9),
                        new VectorSearchResult("ch2", "d2", policies.getId(),
                                0, "Policy content", 0.7)));

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isEqualTo(2);

        String instruction = block.messages().get(0).content();
        assertThat(instruction).contains("Engineering Wiki");
        assertThat(instruction).contains("Company Policies");

        String chunks = block.messages().get(1).content();
        assertThat(chunks).contains("Engineering Wiki");
        assertThat(chunks).contains("Company Policies");
    }

    @Test
    void provideWithNoResults_includesOnlyInstruction() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        Corpus corpus = createCorpus("Wiki");
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of(corpus));
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of());

        ContentBlock block = provider.provide(globalContext(), 5000);

        assertThat(block.included()).isTrue();
        assertThat(block.messages()).hasSize(1);
        assertThat(block.messages().get(0).content()).contains("Wiki");
    }

    // --- Project scope (spec §7.2) ---

    @Test
    void projectScope_passesProjectIdToSearch() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        Corpus corpus = createCorpus("Project Docs");
        when(vectorSearchService.resolveAccessibleCorpora(
                TENANT, USER, PROJECT))
                .thenReturn(List.of(corpus));
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), eq(PROJECT), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of(
                        new VectorSearchResult("ch1", "d1", "c1",
                                0, "Project doc", 0.8)));

        ContentBlock block = provider.provide(projectContext(), 5000);

        assertThat(block.included()).isTrue();
        verify(vectorSearchService).search(
                eq(TENANT), eq(USER), eq(PROJECT), eq(QUERY), isNull(), eq(5));
    }

    // --- Both mode includes pre-retrieval ---

    @Test
    void bothMode_includesPreRetrieval() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        setupTenantMode("BOTH");
        Corpus corpus = createCorpus("Docs");
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of(corpus));
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of(
                        new VectorSearchResult("ch1", "d1", "c1",
                                0, "Content", 0.8)));

        ContentBlock block = provider.provide(globalContext(), 5000);
        assertThat(block.included()).isTrue();
    }

    // --- Knowledge-sources instruction ---

    @Test
    void knowledgeSourcesInstruction_listsAllCorpora() {
        List<Corpus> corpora = List.of(
                createCorpus("API Docs"),
                createCorpus("Runbooks"),
                createCorpus("Architecture Notes"));

        String instruction = provider.buildKnowledgeSourcesInstruction(corpora);

        assertThat(instruction).startsWith(
                RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_HEADER);
        assertThat(instruction).contains("- API Docs");
        assertThat(instruction).contains("- Runbooks");
        assertThat(instruction).contains("- Architecture Notes");
        assertThat(instruction).contains(
                RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_GUIDANCE);
    }

    @Test
    void knowledgeSourcesInstruction_corpusWithNullName_usesId() {
        Corpus noName = new Corpus(TENANT, USER, null,
                null, null, CorpusScope.USER_PRIVATE);
        // The name will be null, so we need a corpus whose getName() returns null
        // Corpus constructor sets name to the parameter, so null is valid
        List<Corpus> corpora = List.of(noName);

        String instruction = provider.buildKnowledgeSourcesInstruction(corpora);
        // Falls back to ID
        assertThat(instruction).contains("- " + noName.getId());
    }

    // --- Attribution formatting ---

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

    // --- Budget trimming ---

    @Test
    void budgetTrimming_reducesChunksWhenOverBudget() {
        when(vectorSearchService.isAvailable(TENANT)).thenReturn(true);
        Corpus corpus = createCorpus("Docs");
        when(vectorSearchService.resolveAccessibleCorpora(TENANT, USER, null))
                .thenReturn(List.of(corpus));

        // Create results with long text that won't fit in a tiny budget
        String longText = "Very detailed technical documentation content. ".repeat(50);
        when(vectorSearchService.search(
                eq(TENANT), eq(USER), isNull(), eq(QUERY), isNull(), eq(5)))
                .thenReturn(List.of(
                        new VectorSearchResult("ch1", "d1", "c1", 0,
                                longText, 0.9),
                        new VectorSearchResult("ch2", "d2", "c1", 1,
                                longText, 0.8),
                        new VectorSearchResult("ch3", "d3", "c1", 2,
                                longText, 0.7)));

        // Very tight budget — should trim to fewer chunks
        ContentBlock block = provider.provide(globalContext(), 200);

        assertThat(block.included()).isTrue();
        // Knowledge-sources instruction should always be present
        assertThat(block.messages()).isNotEmpty();
        assertThat(block.messages().get(0).content())
                .contains(RetrievedKnowledgeProvider.KNOWLEDGE_SOURCES_HEADER);
    }

    // --- Helpers ---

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

    private RegisteredModel createModelWithCapabilities(String capabilitiesJson) {
        RegisteredModel model = new RegisteredModel(
                TENANT, "owner", "GPT-4", MODEL);
        model.setCapabilities(capabilitiesJson);
        return model;
    }

    private void setupTenantMode(String mode) {
        AdminConfigEntry entry = new AdminConfigEntry(TENANT,
                RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY);
        entry.setConfigValue(mode);
        when(adminConfigRepository.findByTenantIdAndConfigKey(
                TENANT, RetrievedKnowledgeProvider.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(entry));
    }
}
