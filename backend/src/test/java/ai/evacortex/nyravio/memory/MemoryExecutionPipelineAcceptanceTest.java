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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.context.AssemblyContext;
import ai.evacortex.nyravio.context.ContentBlock;
import ai.evacortex.nyravio.context.DurableUserFactsProvider;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.tool.ForgetToolHandler;
import ai.evacortex.nyravio.tool.RememberToolHandler;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class MemoryExecutionPipelineAcceptanceTest {

    private static final String TENANT = "t-accept";
    private static final String USER = "u-accept";
    private static final String CHAT_ID = "chat-accept";
    private static final String CORR_ID = "corr-accept";

    @Nested
    class ZeroBudgetAssembly {

        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryModuleConfigResolver configResolver;
        @Mock private MemoryConflictResolver conflictResolver;
        @Mock private MemoryOperationPolicy operationPolicy;

        @Test
        void zeroBudgetSkipsRetrievalAndReturnsEmptyBlock() {
            when(operationPolicy.checkAutoRecall(TENANT, CHAT_ID))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);

            DurableUserFactsProvider provider = new DurableUserFactsProvider(
                    memoryService, configResolver, conflictResolver, operationPolicy);

            AssemblyContext ctx = new AssemblyContext(
                    TENANT, USER, null, CORR_ID, "model", 4096, 1024, CHAT_ID);

            ContentBlock result = provider.provide(ctx, 0);

            assertThat(result.included()).isFalse();
            assertThat(result.messages()).isEmpty();
            assertThat(result.degradationReason()).isEqualTo("no context budget");
            verify(memoryService, never()).retrieveForContext(any(), any(), any(), any(), anyInt(), any());
            verify(configResolver, never()).resolve(any());
        }
    }

    @Nested
    class FollowUpRecheckWithStaleFacts {

        @Mock private MemoryModuleConfigResolver configResolver;
        @Mock private MemoryOperationPolicy operationPolicy;
        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryUsageAccountingService usageAccountingService;

        private MemoryToolInstructionStage stage;
        private ProviderRoute route;

        @BeforeEach
        void setUp() {
            stage = new MemoryToolInstructionStage(
                    configResolver, operationPolicy, memoryService, usageAccountingService);
            route = new ProviderRoute(mock(ProviderConnection.class), TENANT, CORR_ID);
            when(configResolver.resolve(TENANT)).thenReturn(activeConfig());
            when(operationPolicy.checkAutoRecall(any(), any()))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
            when(operationPolicy.checkAutoExtraction(any(), any()))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        }

        @Test
        void forgottenFactExcludedOnFollowUpRecheck() {
            UserFact fact1 = stubFactWithVersion("f1", "User likes Java", 0);
            UserFact fact2 = stubFactWithVersion("f2", "User works at ACME", 0);

            when(memoryService.verifyActiveByIds(
                    eq(TENANT), eq(USER), any(), eq(List.of("f1", "f2"))))
                    .thenReturn(List.of(fact1));

            ChatCompletionRequest followUp = requestWithToolResultsAndMemory(
                    List.of(fact1, fact2));

            ChatCompletionRequest result = stage.beforeModelDispatch(followUp, route);

            int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(
                    result.messages());
            assertThat(memIdx).isGreaterThanOrEqualTo(0);
            assertThat(result.messages().get(memIdx).content())
                    .contains("User likes Java")
                    .doesNotContain("User works at ACME");
            assertThat(result.auxiliaryFields().get("nyravio.memory_facts_count"))
                    .isEqualTo("1");
            assertThat(result.auxiliaryFields().get("nyravio.memory_fact_ids"))
                    .isEqualTo("f1:0");
        }
    }

    @Nested
    class ConfirmedUsageRecording {

        @Mock private MemoryModuleConfigResolver configResolver;
        @Mock private MemoryOperationPolicy operationPolicy;
        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryUsageAccountingService usageAccountingService;

        private MemoryToolInstructionStage stage;

        @BeforeEach
        void setUp() {
            stage = new MemoryToolInstructionStage(
                    configResolver, operationPolicy, memoryService, usageAccountingService);
        }

        @Test
        void recordsUsageWithPostValidationFactIds() {
            Map<String, String> aux = new HashMap<>();
            aux.put("nyravio.memory_fact_ids", "f1:0,f2:3");
            ChatCompletionRequest validated = new ChatCompletionRequest(
                    "model", List.of(), true, null, null, List.of(),
                    null, null, null, null, aux);

            stage.recordDispatchedUsage(validated, "req-usage-1");

            verify(usageAccountingService).recordUsage(eq("req-usage-1"), any());
        }

        @Test
        void noFactIdsSkipsUsageRecording() {
            ChatCompletionRequest request = new ChatCompletionRequest(
                    "model", List.of(), true, null, null, List.of(),
                    null, null, null, null, Map.of());

            stage.recordDispatchedUsage(request, "req-no-facts");

            verify(usageAccountingService, never()).recordUsage(any(), any());
        }
    }

    @Nested
    class RevisionAwareVectorIndexing {

        @Mock private MemoryFactVectorRepository vectorRepository;
        @Mock private EmbeddingAdapterResolver embeddingResolver;
        @Mock private UserFactRepository factRepository;
        @Mock private EmbeddingAdapter adapter;

        private MemoryVectorService vectorService;

        @BeforeEach
        void setUp() {
            vectorService = new MemoryVectorService(
                    vectorRepository, embeddingResolver, factRepository);
        }

        @Test
        void outdatedVersionSkipsIndexing() {
            when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
            UserFact superseded = stubFactWithVersion("f1", "old content", 2);
            when(factRepository.findById("f1")).thenReturn(Optional.of(superseded));

            UserFact original = stubFactWithVersion("f1", "old content", 1);

            vectorService.indexFact(original, 1);

            verify(vectorRepository, never()).save(any());
        }

        @Test
        void matchingVersionIndexesSuccessfully() {
            when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
            when(adapter.encode(any())).thenReturn(new float[]{1.0f, 0.0f, 0.0f});
            when(adapter.modelId()).thenReturn("test-model");

            UserFact fact = stubFactWithVersion("f1", "user fact content", 0);
            when(factRepository.findById("f1")).thenReturn(Optional.of(fact));
            when(vectorRepository.findById("f1")).thenReturn(Optional.empty());

            vectorService.indexFact(fact, 0);

            verify(vectorRepository).save(any(MemoryFactVector.class));
        }

        @Test
        void batchIndexWithNegativeVersionSkipsCheck() {
            when(embeddingResolver.resolve(TENANT)).thenReturn(Optional.of(adapter));
            when(adapter.encode(any())).thenReturn(new float[]{1.0f, 0.0f});
            when(adapter.modelId()).thenReturn("test-model");
            when(vectorRepository.findById(any())).thenReturn(Optional.empty());

            UserFact fact = stubFactWithVersion("f1", "some content", 0);

            vectorService.indexFact(fact, -1);

            verify(factRepository, never()).findById(any());
            verify(vectorRepository).save(any(MemoryFactVector.class));
        }
    }

    @Nested
    class SemanticDedupWithEmbeddings {

        @Mock private UserFactRepository factRepository;
        @Mock private MemoryModuleConfigResolver configResolver;
        @Mock private MemoryVectorService vectorService;

        private MemoryDeduplicationService dedupService;

        @BeforeEach
        void setUp() {
            dedupService = new MemoryDeduplicationService(
                    factRepository, configResolver, vectorService);
            lenient().when(configResolver.resolve(any())).thenReturn(activeConfig());
        }

        @Test
        void usesVectorServiceWhenAvailable() {
            UserFact existing = stubFact("f1", "user prefers dark mode");
            when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    any(), any(), any(Pageable.class)))
                    .thenReturn(List.of(existing));
            when(vectorService.isAvailable(TENANT)).thenReturn(true);
            when(vectorService.findSimilar(eq(TENANT), any(), eq("User likes dark themes"), eq(1)))
                    .thenReturn(List.of(
                            new MemoryVectorService.ScoredFactId("f1", 0.95)));

            List<UserFact> candidates = dedupService.findSimilarityCandidates(
                    TENANT, USER, null, "User likes dark themes");

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().getId()).isEqualTo("f1");
            verify(vectorService).findSimilar(eq(TENANT), any(), any(), eq(1));
        }

        @Test
        void fallsBackToJaccardWhenVectorUnavailable() {
            UserFact existing = stubFact("f1", "user prefers dark mode theme");
            when(factRepository.findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                    any(), any(), any(Pageable.class)))
                    .thenReturn(List.of(existing));
            when(vectorService.isAvailable(TENANT)).thenReturn(false);

            List<UserFact> candidates = dedupService.findSimilarityCandidates(
                    TENANT, USER, null, "User prefers dark mode theme always");

            assertThat(candidates).hasSize(1);
            verify(vectorService, never()).findSimilar(any(), any(), any(), anyInt());
        }
    }

    @Nested
    class MalformedRelationRejection {

        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryOperationPolicy operationPolicy;
        @Mock private MemoryGroundingService groundingService;

        private RememberToolHandler handler;

        @BeforeEach
        void setUp() {
            ObjectMapper mapper = JsonMapper.builder().build();
            handler = new RememberToolHandler(
                    memoryService, operationPolicy, groundingService, mapper);
            when(operationPolicy.checkAutoExtraction(any(), any()))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        }

        @Test
        void typoRelationTypeReturnsFailure() throws Exception {
            AccumulatedToolCall call = new AccumulatedToolCall(
                    0, "tc1", "remember",
                    "{\"fact\":\"User prefers Rust\","
                            + "\"relation\":{\"type\":\"SUPERSEDE\"}}");
            ToolDispatchContext context = new ToolDispatchContext(
                    TENANT, USER, null, CORR_ID, CHAT_ID);

            ToolCallResult result = handler.execute(call, context).get();

            assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
            String error = ((ToolCallResult.Failure) result).errorMessage();
            assertThat(error).contains("SUPERSEDE");
            assertThat(error).contains("independent, equivalent, supersedes");
        }

        @Test
        void validRelationTypeProceeds() throws Exception {
            when(groundingService.verifySource(any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryGroundingService.GroundingResult(
                            true, null, "msg-1", "user", null, 0));
            when(memoryService.storeFact(any()))
                    .thenReturn(new MemoryOperationResult.Stored(
                            stubFact("f-new", "User prefers Rust")));

            AccumulatedToolCall call = new AccumulatedToolCall(
                    0, "tc1", "remember",
                    "{\"fact\":\"User prefers Rust\","
                            + "\"relation\":{\"type\":\"supersedes\","
                            + "\"target\":\"User prefers Python\"}}");
            ToolDispatchContext context = new ToolDispatchContext(
                    TENANT, USER, null, CORR_ID, CHAT_ID);

            ToolCallResult result = handler.execute(call, context).get();

            assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        }
    }

    @Nested
    class NeedsClarificationLifecycle {

        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryOperationPolicy operationPolicy;

        private ForgetToolHandler handler;

        @BeforeEach
        void setUp() {
            ObjectMapper mapper = JsonMapper.builder().build();
            handler = new ForgetToolHandler(memoryService, operationPolicy, mapper);
            when(operationPolicy.checkAutoExtraction(any(), any()))
                    .thenReturn(MemoryOperationPolicy.PolicyResult.OK);
        }

        @Test
        void needsClarificationBlocksSubsequentRetry() throws Exception {
            UserFact candidate1 = stubFact("fc1", "User likes dark mode");
            UserFact candidate2 = stubFact("fc2", "User likes dark theme");
            when(memoryService.forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryOperationResult.NeedsClarification(
                            List.of(candidate1, candidate2)));

            String executionId = "exec-clarify-1";
            AccumulatedToolCall firstCall = new AccumulatedToolCall(
                    0, "tc1", "forget",
                    "{\"description\":\"dark mode preference\"}");
            ToolDispatchContext context = new ToolDispatchContext(
                    TENANT, USER, null, CORR_ID, CHAT_ID,
                    null, null, null, executionId);

            ToolCallResult firstResult = handler.execute(firstCall, context).get();
            assertThat(firstResult).isInstanceOf(ToolCallResult.Success.class);
            String firstBody = ((ToolCallResult.Success) firstResult).content();
            assertThat(firstBody).contains("needs_clarification");
            assertThat(firstBody).contains("requires_user_action");

            AccumulatedToolCall retryCall = new AccumulatedToolCall(
                    1, "tc2", "forget",
                    "{\"description\":\"the dark mode one\"}");

            ToolCallResult retryResult = handler.execute(retryCall, context).get();
            assertThat(retryResult).isInstanceOf(ToolCallResult.Failure.class);
            assertThat(((ToolCallResult.Failure) retryResult).errorMessage())
                    .contains("User confirmation is required");
        }

        @Test
        void differentExecutionIdNotBlocked() throws Exception {
            UserFact candidate = stubFact("fc3", "User likes Java");
            when(memoryService.forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryOperationResult.NeedsClarification(
                            List.of(candidate)));

            AccumulatedToolCall call = new AccumulatedToolCall(
                    0, "tc1", "forget",
                    "{\"description\":\"Java preference\"}");
            ToolDispatchContext ctx1 = new ToolDispatchContext(
                    TENANT, USER, null, CORR_ID, CHAT_ID,
                    null, null, null, "exec-1");

            handler.execute(call, ctx1).get();

            when(memoryService.forgetByDescriptionV2(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(new MemoryOperationResult.Forgotten(List.of(candidate), 1));

            ToolDispatchContext ctx2 = new ToolDispatchContext(
                    TENANT, USER, null, CORR_ID, CHAT_ID,
                    null, null, null, "exec-2");

            ToolCallResult result = handler.execute(call, ctx2).get();
            assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        }
    }

    @Nested
    class PolicyDisabledMidConversation {

        @Mock private MemoryModuleConfigResolver configResolver;
        @Mock private MemoryOperationPolicy operationPolicy;
        @Mock private PersonalMemoryService memoryService;
        @Mock private MemoryUsageAccountingService usageAccountingService;

        private MemoryToolInstructionStage stage;
        private ProviderRoute route;

        @BeforeEach
        void setUp() {
            stage = new MemoryToolInstructionStage(
                    configResolver, operationPolicy, memoryService, usageAccountingService);
            route = new ProviderRoute(mock(ProviderConnection.class), TENANT, CORR_ID);
            when(configResolver.resolve(TENANT)).thenReturn(activeConfig());
        }

        @Test
        void policyDisabledStripsMemoryAndTools() {
            when(operationPolicy.checkAutoRecall(any(), any()))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));
            when(operationPolicy.checkAutoExtraction(any(), any()))
                    .thenReturn(new MemoryOperationPolicy.PolicyResult(false, "disabled"));

            UserFact fact = stubFactWithVersion("f1", "User likes Java", 0);
            ChatCompletionRequest request = requestWithToolResultsMemoryAndTools(
                    List.of(fact));

            ChatCompletionRequest result = stage.beforeModelDispatch(request, route);

            int memIdx = MemoryToolInstructionStage.findMemoryFactsMessageIndex(
                    result.messages());
            assertThat(memIdx).isEqualTo(-1);

            assertThat(result.tools().stream().map(ToolDefinition::name).toList())
                    .doesNotContain("remember", "forget");

            assertThat(result.auxiliaryFields())
                    .doesNotContainKeys("nyravio.memory_facts_count",
                            "nyravio.memory_fact_ids");

            verify(memoryService, never()).verifyActiveByIds(any(), any(), any(), any());
        }
    }

    // ── Shared helpers ─────────────────────────────────────────────────

    private static UserFact stubFact(String id, String content) {
        return stubFactWithVersion(id, content, 0);
    }

    private static UserFact stubFactWithVersion(String id, String content, long version) {
        UserFact fact = new UserFact(TENANT, USER, content, "general", null, null, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(fact, id);
            var versionField = UserFact.class.getDeclaredField("version");
            versionField.setAccessible(true);
            versionField.set(fact, version);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return fact;
    }

    private static MemoryModuleConfig activeConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2,
                1.5, 0.5, 120, 300, 300, 500, true, null,
                "Known facts about the current user:", "");
    }

    private static String factIds(List<UserFact> facts) {
        return facts.stream()
                .map(f -> f.getId() + ":" + f.getVersion())
                .collect(Collectors.joining(","));
    }

    private static ChatCompletionRequest requestWithToolResultsAndMemory(
            List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, activeConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        messages.add(new MessageEntry(LlmRole.ASSISTANT, null, null,
                "[{\"id\":\"tc1\",\"name\":\"remember\",\"arguments\":\"{}\"}]"));
        messages.add(new MessageEntry(LlmRole.TOOL, "{\"status\":\"ok\"}", "tc1", null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        aux.put("nyravio.memory_fact_ids", factIds(facts));
        return new ChatCompletionRequest(
                "model", messages, true, null, null, List.of(), null, null, null,
                new RequestMetadata(USER, null, CORR_ID), aux);
    }

    private static ChatCompletionRequest requestWithToolResultsMemoryAndTools(
            List<UserFact> facts) {
        List<MessageEntry> messages = new ArrayList<>();
        messages.add(new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        String body = DurableUserFactsProvider.formatFactBlock(facts, activeConfig());
        messages.add(new MessageEntry(LlmRole.USER, body, null, null));
        messages.add(new MessageEntry(LlmRole.USER, "Hello", null, null));
        messages.add(new MessageEntry(LlmRole.ASSISTANT, null, null,
                "[{\"id\":\"tc1\",\"name\":\"remember\",\"arguments\":\"{}\"}]"));
        messages.add(new MessageEntry(LlmRole.TOOL, "{\"status\":\"ok\"}", "tc1", null));
        Map<String, String> aux = new HashMap<>();
        aux.put("nyravio.memory_facts_count", String.valueOf(facts.size()));
        aux.put("nyravio.memory_fact_ids", factIds(facts));
        return new ChatCompletionRequest(
                "model", messages, true, null, null,
                List.of(
                        new ToolDefinition("remember", "Remember a fact", "{}"),
                        new ToolDefinition("forget", "Forget a fact", "{}"),
                        new ToolDefinition("other_tool", "Other", "{}")),
                null, null, null,
                new RequestMetadata(USER, null, CORR_ID), aux);
    }
}
