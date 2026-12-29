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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class SystemPromptProviderTest {
    private static String interactiveBase() {
        return String.join("\n\n", SystemPromptProvider.PLATFORM_BASE_PROMPT, SystemPromptProvider.INTERACTIVE_GUIDANCE);
    }


    private static final String TENANT_ID = "test-tenant";
    private static final String USER_ID = "user-1";
    private static final String MODEL_ID = "gpt-4o";
    private static final String CHAT_ID = "chat-1";
    private static final String TENANT_PROMPT = "You serve Acme Corp.";
    private static final String MODEL_PROMPT = "You are a code reviewer.";
    private static final String THREAD_OVERRIDE = "Be brief and casual.";
    private static final String PROJECT_ID = "proj-1";
    private static final String PROJECT_PROMPT =
            "Focus on the billing module requirements.";

    private final ObjectMapper mapper = new ObjectMapper();
    private AdminConfigService adminConfigService;
    private ModelRepository modelRepository;
    private ThreadRepository threadRepository;
    private ProjectRepository projectRepository;
    private SystemPromptProvider provider;

    @BeforeEach
    void setUp() {
        adminConfigService = mock(AdminConfigService.class);
        modelRepository = mock(ModelRepository.class);
        threadRepository = mock(ThreadRepository.class);
        projectRepository = mock(ProjectRepository.class);
        when(modelRepository.findByIdAndTenantId("registered", TENANT_ID))
                .thenReturn(Optional.of(new RegisteredModel(TENANT_ID, "owner", "Test Model", MODEL_ID)));
        provider = new SystemPromptProvider(
                adminConfigService, modelRepository,
                threadRepository, projectRepository);
    }

    private AssemblyContext context() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, null, "corr-1",
                MODEL_ID, 128_000, 4096, CHAT_ID, null, "registered");
    }

    private AssemblyContext contextWithoutChat() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, null, "corr-1",
                MODEL_ID, 128_000, 4096, null, null, "registered");
    }

    private AssemblyContext contextWithoutUser() {
        return new AssemblyContext(
                TENANT_ID, null, null, "corr-1",
                MODEL_ID, 128_000, 4096, CHAT_ID, null, "registered");
    }

    private AssemblyContext minimalContext() {
        return new AssemblyContext(
                null, null, null, null,
                null, 128_000, 4096, null);
    }

    private AssemblyContext contextWithProject() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, PROJECT_ID, "corr-1",
                MODEL_ID, 128_000, 4096, CHAT_ID, null, "registered");
    }

    private AssemblyContext contextWithProjectNoChat() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, PROJECT_ID, "corr-1",
                MODEL_ID, 128_000, 4096, null, null, "registered");
    }

    private void configureProjectPrompt(String prompt) {
        Project project = new Project(TENANT_ID, "owner", "Test", null);
        project.setSystemPrompt(prompt);
        when(projectRepository.findByIdAndTenantId(
                PROJECT_ID, TENANT_ID))
                .thenReturn(Optional.of(project));
    }

    private void configureAdminConfig(String defaultPrompt,
                                      String overrideMode) {
        ObjectNode config = mapper.createObjectNode();
        if (defaultPrompt != null) {
            config.put(SystemPromptProvider.CONFIG_FIELD_DEFAULT,
                    defaultPrompt);
        }
        if (overrideMode != null) {
            config.put(
                    SystemPromptProvider.CONFIG_FIELD_OVERRIDE_MODE,
                    overrideMode);
        }
        when(adminConfigService.read(
                SystemPromptProvider.ADMIN_CONFIG_KEY))
                .thenReturn(Optional.of(config));
    }

    private void configureModelPrompt(String prompt) {
        RegisteredModel model = new RegisteredModel(
                TENANT_ID, "owner", "Test Model", MODEL_ID);
        model.setCustomSystemPrompt(prompt);
        when(modelRepository
                .findByIdAndTenantId("registered", TENANT_ID))
                .thenReturn(Optional.of(model));
    }

    private void configureThreadOverride(String override) {
        ChatThread thread = new ChatThread(
                TENANT_ID, USER_ID, "Thread", null, MODEL_ID, override);
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                CHAT_ID, TENANT_ID, USER_ID))
                .thenReturn(Optional.of(thread));
    }

    @Test
    void instructionsAreRequired() {
        assertThat(provider.category()).isEqualTo(ai.evacortex.nyravio.llm.StageCategory.REQUIRED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void requiredInstructionsAreAssembledOnceAndRetainedByFinalValidation(boolean enabled) {
        configureAdminConfig(TENANT_PROMPT, "append");
        configureProjectPrompt(PROJECT_PROMPT);
        var properties = new ContextEngineProperties(enabled, 128_000, 4096, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ContextAssembler(properties, new BudgetPlanner(properties),
                new TelemetryRingBuffer(200, 3600), java.util.List.of(), null);
        var pipeline = new ai.evacortex.nyravio.llm.PromptPipeline(java.util.List.of(provider,
                new ContextEnginePipelineStage(properties, assembler)));
        var request = new ai.evacortex.nyravio.llm.ChatCompletionRequest(MODEL_ID,
                java.util.List.of(new ai.evacortex.nyravio.llm.MessageEntry(LlmRole.USER, "Question", null, null)),
                true, null, null, java.util.List.of(), null, null, null,
                new ai.evacortex.nyravio.llm.RequestMetadata(USER_ID, PROJECT_ID, "request"),
                java.util.Map.of("chat_id", CHAT_ID, PipelineRequestKeys.RESOLVED_MODEL_ID, "registered",
                        PipelineRequestKeys.MODEL_PROMPT, MODEL_PROMPT,
                        PipelineRequestKeys.THREAD_PROMPT, THREAD_OVERRIDE));
        var route = new ai.evacortex.nyravio.llm.ProviderRoute(null, TENANT_ID, "request");

        var prepared = pipeline.applyPreDispatch(request, route);
        var dispatch = pipeline.validateFinalRequest(prepared, route);
        var continuation = pipeline.validateFinalRequest(dispatch, route);
        assertThat(continuation.messages()).isEqualTo(dispatch.messages()).hasSize(4);
        assertThat(dispatch.messages().getFirst().content())
                .contains(SystemPromptProvider.PLATFORM_BASE_PROMPT, TENANT_PROMPT, MODEL_PROMPT)
                .doesNotContain(THREAD_OVERRIDE);
        assertThat(dispatch.messages().get(1).role()).isEqualTo(LlmRole.USER);
        assertThat(dispatch.messages().get(1).content()).contains(PROJECT_PROMPT);
        assertThat(dispatch.messages().get(2).role()).isEqualTo(LlmRole.USER);
        assertThat(dispatch.messages().get(2).content()).contains(THREAD_OVERRIDE);
        verify(adminConfigService, org.mockito.Mockito.times(3)).read(SystemPromptProvider.ADMIN_CONFIG_KEY);
        verify(projectRepository).findByIdAndTenantId(PROJECT_ID, TENANT_ID);
        org.mockito.Mockito.verifyNoInteractions(threadRepository);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void policyRefreshPrecedesFinalBudgetAndFailsClosed(boolean enabled) {
        var config = mapper.createObjectNode().put("policy", "Old policy");
        when(adminConfigService.read(any())).thenReturn(Optional.of(config));
        var props = new ContextEngineProperties(enabled, 8192, 512, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var asm = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), java.util.List.of(), null);
        var pipeline = new PromptPipeline(java.util.List.of(provider, new ContextEnginePipelineStage(props, asm),
                new FinalRequestValidationStage(asm, ai.evacortex.nyravio.skill.SkillFixture.disclosure())));
        var route = new ProviderRoute(null, TENANT_ID, "request");
        var prepared = pipeline.applyPreDispatch(new ChatCompletionRequest(MODEL_ID,
                java.util.List.of(new MessageEntry(LlmRole.USER, "Question", null, null)), true, null, 512,
                null, null, null, null, null, null), route);
        config.put("policy", "Current policy");
        var next = pipeline.validateFinalRequest(prepared, route);
        assertThat(next.messages().getFirst().content()).containsOnlyOnce("Current policy").doesNotContain("Old policy");
        config.put("policy", "mandatory ".repeat(20000));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pipeline.validateFinalRequest(next, route))
                .isInstanceOf(PromptPipeline.BudgetExceeded.class);
        config.put("policy", 3);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pipeline.validateFinalRequest(next, route))
                .isInstanceOf(IllegalStateException.class);
        when(adminConfigService.read(any())).thenThrow(new IllegalStateException("Unavailable"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pipeline.validateFinalRequest(next, route))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void platformBasePromptAlwaysPresent() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.contentClass())
                .isEqualTo(ContentClass.BASE_INSTRUCTIONS);
        assertThat(block.messages()).hasSize(1);
        assertThat(block.messages().getFirst().role())
                .isEqualTo(LlmRole.SYSTEM);
        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void tenantDefaultPromptAppended() {
        configureAdminConfig(TENANT_PROMPT, null);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content)
                .startsWith(SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(TENANT_PROMPT);
        assertThat(content).contains(
                SystemPromptProvider.SOURCE_SEPARATOR);
    }

    @Test
    void modelSpecificPromptAppended() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureModelPrompt(MODEL_PROMPT);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content)
                .startsWith(SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(MODEL_PROMPT);
    }

    @Test
    void allSourcesConcatenatedInOrder() {
        configureAdminConfig(TENANT_PROMPT, null);
        configureModelPrompt(MODEL_PROMPT);

        ContentBlock block = provider.provide(
                contextWithoutChat(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        int platformPos = content.indexOf(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        int tenantPos = content.indexOf(TENANT_PROMPT);
        int modelPos = content.indexOf(MODEL_PROMPT);
        assertThat(platformPos).isLessThan(tenantPos);
        assertThat(tenantPos).isLessThan(modelPos);
    }

    @Test
    void threadOverrideReplaceModeDiscardsPriorities2Through5() {
        configureAdminConfig(TENANT_PROMPT, null);
        configureModelPrompt(MODEL_PROMPT);
        configureThreadOverride(THREAD_OVERRIDE);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(THREAD_OVERRIDE);
        assertThat(content).doesNotContain(TENANT_PROMPT);
        assertThat(content).doesNotContain(MODEL_PROMPT);
    }

    @Test
    void threadOverrideReplaceModePreservesPlatformBase() {
        configureAdminConfig(null, null);
        configureThreadOverride(THREAD_OVERRIDE);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content)
                .startsWith(SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(THREAD_OVERRIDE);
    }

    @Test
    void threadOverrideAppendModeKeepsAllSources() {
        configureAdminConfig(TENANT_PROMPT, "append");
        configureModelPrompt(MODEL_PROMPT);
        configureThreadOverride(THREAD_OVERRIDE);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(TENANT_PROMPT);
        assertThat(content).contains(MODEL_PROMPT);
        assertThat(content).contains(THREAD_OVERRIDE);

        int platformPos = content.indexOf(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        int tenantPos = content.indexOf(TENANT_PROMPT);
        int modelPos = content.indexOf(MODEL_PROMPT);
        int threadPos = content.indexOf(THREAD_OVERRIDE);
        assertThat(platformPos).isLessThan(tenantPos);
        assertThat(tenantPos).isLessThan(modelPos);
        assertThat(modelPos).isLessThan(threadPos);
    }

    @Test
    void emptyTenantPromptIsSkipped() {
        configureAdminConfig("", null);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content)
                .isEqualTo(interactiveBase());
    }

    @Test
    void blankTenantPromptIsSkipped() {
        configureAdminConfig("   ", null);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content)
                .isEqualTo(interactiveBase());
    }

    @Test
    void missingAdminConfigReturnsOnlyPlatformPrompt() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void unavailableResolvedModelAbortsAssembly() {
        when(modelRepository.findByIdAndTenantId("registered", TENANT_ID)).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.provide(context(), 500))
                .hasMessage("Resolved model instruction source unavailable");
    }

    @Test
    void modelWithNullCustomPromptIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        RegisteredModel model = new RegisteredModel(
                TENANT_ID, "owner", "Model", MODEL_ID);
        when(modelRepository
                .findByIdAndTenantId("registered", TENANT_ID))
                .thenReturn(Optional.of(model));

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void noChatIdSkipsThreadLookup() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        provider.provide(contextWithoutChat(), 500);

        verify(threadRepository, never())
                .findByIdAndTenantIdAndOwnerId(any(), any(), any());
    }

    @Test
    void noUserIdSkipsThreadLookup() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        provider.provide(contextWithoutUser(), 500);

        verify(threadRepository, never())
                .findByIdAndTenantIdAndOwnerId(any(), any(), any());
    }

    @Test
    void threadNotFoundIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                CHAT_ID, TENANT_ID, USER_ID))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void threadWithBlankOverrideIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureThreadOverride("   ");

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void tokenCountIsAccurate() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        int expectedTokens = TokenEstimator.estimate(block.messages());
        assertThat(block.tokenCount()).isEqualTo(expectedTokens);
    }

    @Test
    void contentBlockFieldsAreCorrect() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.contentClass())
                .isEqualTo(ContentClass.BASE_INSTRUCTIONS);
        assertThat(block.included()).isTrue();
        assertThat(block.itemCount()).isEqualTo(1);
        assertThat(block.confidence()).isEqualTo(1.0);
        assertThat(block.degradationReason()).isNull();
        assertThat(block.tokenCount()).isPositive();
    }

    @Test
    void adminConfigFailureAbortsAssembly() {
        when(adminConfigService.read(any()))
                .thenThrow(new RuntimeException("DB down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.provide(context(), 500))
                .hasMessage("DB down");
    }

    @Test
    void modelRepositoryFailureAbortsAssembly() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(modelRepository
                .findByIdAndTenantId("registered", TENANT_ID))
                .thenThrow(new RuntimeException("DB down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.provide(context(), 500))
                .hasMessage("DB down");
    }

    @Test
    void threadRepositoryFailureAbortsAssembly() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                any(), any(), any()))
                .thenThrow(new RuntimeException("DB down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.provide(context(), 500))
                .hasMessage("DB down");
    }

    @Test
    void nullTenantIdSkipsModelLookup() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        provider.provide(minimalContext(), 500);

        verify(modelRepository, never())
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        any(), any());
    }

    @Test
    void nullModelIdentifierSkipsModelLookup() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        AssemblyContext ctx = new AssemblyContext(
                TENANT_ID, USER_ID, null, "corr-1",
                null, 128_000, 4096, null);

        provider.provide(ctx, 500);

        verify(modelRepository, never())
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        any(), any());
    }

    @Test
    void assembleMethodPlatformOnlyWhenNoSources() {
        String result = provider.assemble(null, null, null, false);

        assertThat(result)
                .isEqualTo(interactiveBase());
    }

    @Test
    void assembleMethodConcatenatesAllSources() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, null, false);

        String expected = SystemPromptProvider.PLATFORM_BASE_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + TENANT_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + SystemPromptProvider.INTERACTIVE_GUIDANCE
                + SystemPromptProvider.SOURCE_SEPARATOR + MODEL_PROMPT;
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void assembleMethodReplaceModePlatformPlusOverride() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, THREAD_OVERRIDE, false);

        String expected = interactiveBase();
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void assembleMethodAppendModeAllSources() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, THREAD_OVERRIDE, true);

        assertThat(result)
                .contains(SystemPromptProvider.PLATFORM_BASE_PROMPT)
                .contains(TENANT_PROMPT)
                .contains(MODEL_PROMPT)
                .doesNotContain(THREAD_OVERRIDE);
    }

    @Test
    void extractTextReturnsNullForMissingField() {
        ObjectNode json = mapper.createObjectNode();

        String result = provider.extractText(json, "nonexistent");

        assertThat(result).isNull();
    }

    @Test
    void extractTextReturnsNullForNullNode() {
        ObjectNode json = mapper.createObjectNode();
        json.putNull("field");

        String result = provider.extractText(json, "field");

        assertThat(result).isNull();
    }

    @Test
    void extractTextReturnsValueForValidString() {
        ObjectNode json = mapper.createObjectNode();
        json.put("field", "hello");

        String result = provider.extractText(json, "field");

        assertThat(result).isEqualTo("hello");
    }

    @Test
    void extractTextReturnsNullForBlankString() {
        ObjectNode json = mapper.createObjectNode();
        json.put("field", "   ");

        String result = provider.extractText(json, "field");

        assertThat(result).isNull();
    }

    @Test
    void extractTextReturnsNullForNullJson() {
        assertThat(provider.extractText(null, "field")).isNull();
    }

    @Test
    void isAppendModeReturnsTrueOnFreshInstall() {
        assertThat(provider.isAppendMode(null)).isTrue();
    }

    @Test
    void isAppendModeReturnsTrueWhenConfigured() {
        ObjectNode config = mapper.createObjectNode();
        config.put(SystemPromptProvider.CONFIG_FIELD_OVERRIDE_MODE,
                "append");

        assertThat(provider.isAppendMode(config)).isTrue();
    }

    @Test
    void isAppendModeReturnsFalseForReplace() {
        ObjectNode config = mapper.createObjectNode();
        config.put(SystemPromptProvider.CONFIG_FIELD_OVERRIDE_MODE,
                "replace");

        assertThat(provider.isAppendMode(config)).isFalse();
    }

    @Test
    void readModelPromptReturnsNullForNullTenant() {
        assertThat(provider.readModelPrompt(null, MODEL_ID, null)).isNull();
    }

    @Test
    void readModelPromptReturnsNullForNullModel() {
        assertThat(provider.readModelPrompt(TENANT_ID, null, null)).isNull();
    }

    @Test
    void readThreadOverrideReturnsNullForNullChatId() {
        assertThat(provider.readThreadOverride(
                null, TENANT_ID, USER_ID)).isNull();
    }

    @Test
    void readThreadOverrideReturnsNullForNullTenant() {
        assertThat(provider.readThreadOverride(
                CHAT_ID, null, USER_ID)).isNull();
    }

    @Test
    void readThreadOverrideReturnsNullForNullUser() {
        assertThat(provider.readThreadOverride(
                CHAT_ID, TENANT_ID, null)).isNull();
    }

    @Test
    void overrideModeCaseIsSensitive() {
        ObjectNode config = mapper.createObjectNode();
        config.put(SystemPromptProvider.CONFIG_FIELD_OVERRIDE_MODE,
                "APPEND");

        assertThat(provider.isAppendMode(config)).isFalse();
    }

    @Test
    void threadOverrideWithReplaceModeOnlyShowsPlatformAndOverride() {
        String result = provider.assemble(
                "tenant", "model", "thread-only value", false);

        assertThat(result).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(result).doesNotContain("thread-only value");
        assertThat(result).doesNotContain("tenant");
        assertThat(result).doesNotContain("model");
        assertThat(result).doesNotContain("project");
    }

    @Test
    void messageRoleIsSystem() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().role())
                .isEqualTo(LlmRole.SYSTEM);
    }

    @Test
    void messageHasNoToolFields() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().toolCallId()).isNull();
        assertThat(block.messages().getFirst().toolCalls()).isNull();
    }

    // --- Project prompt tests ---

    @Test
    void projectPromptIncludedWhenPresent() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureProjectPrompt(PROJECT_PROMPT);

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content).contains(PROJECT_PROMPT);
        assertThat(content).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void projectPromptAppearsAfterModelPrompt() {
        configureAdminConfig(TENANT_PROMPT, null);
        configureModelPrompt(MODEL_PROMPT);
        configureProjectPrompt(PROJECT_PROMPT);

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        int tenantPos = content.indexOf(TENANT_PROMPT);
        int modelPos = content.indexOf(MODEL_PROMPT);
        int projectPos = content.indexOf(PROJECT_PROMPT);
        assertThat(tenantPos).isLessThan(modelPos);
        assertThat(modelPos).isLessThan(projectPos);
    }

    @Test
    void projectPromptNullIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void projectPromptBlankIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureProjectPrompt("   ");

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void projectNotFoundIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(projectRepository.findByIdAndTenantId(
                PROJECT_ID, TENANT_ID))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(interactiveBase());
    }

    @Test
    void threadOverrideReplaceModeDiscardsProjectPrompt() {
        configureAdminConfig(TENANT_PROMPT, null);
        configureModelPrompt(MODEL_PROMPT);
        configureProjectPrompt(PROJECT_PROMPT);
        configureThreadOverride(THREAD_OVERRIDE);

        ContentBlock block = provider.provide(
                contextWithProject(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(content).contains(THREAD_OVERRIDE);
        assertThat(content).doesNotContain(TENANT_PROMPT);
        assertThat(content).doesNotContain(MODEL_PROMPT);
        assertThat(content).doesNotContain(PROJECT_PROMPT);
    }

    @Test
    void threadOverrideAppendModePreservesProjectPrompt() {
        configureAdminConfig(TENANT_PROMPT, "append");
        configureModelPrompt(MODEL_PROMPT);
        configureProjectPrompt(PROJECT_PROMPT);
        configureThreadOverride(THREAD_OVERRIDE);

        ContentBlock block = provider.provide(
                contextWithProject(), 500);

        String content = block.messages().stream().map(ai.evacortex.nyravio.llm.MessageEntry::content)
                .collect(java.util.stream.Collectors.joining("\n\n"));
        assertThat(content).contains(TENANT_PROMPT);
        assertThat(content).contains(MODEL_PROMPT);
        assertThat(content).contains(PROJECT_PROMPT);
        assertThat(content).contains(THREAD_OVERRIDE);

        int modelPos = content.indexOf(MODEL_PROMPT);
        int projectPos = content.indexOf(PROJECT_PROMPT);
        int threadPos = content.indexOf(THREAD_OVERRIDE);
        assertThat(modelPos).isLessThan(projectPos);
        assertThat(projectPos).isLessThan(threadPos);
    }

    @Test
    void nullProjectIdSkipsProjectLookup() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        provider.provide(context(), 500);

        verify(projectRepository, never())
                .findByIdAndTenantId(any(), any());
    }

    @Test
    void projectRepositoryFailureAbortsAssembly() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(projectRepository.findByIdAndTenantId(any(), any()))
                .thenThrow(new RuntimeException("DB down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> provider.provide(contextWithProject(), 500))
                .hasMessage("DB down");
    }

    @Test
    void readProjectPromptReturnsNullForNullProjectId() {
        assertThat(provider.readProjectPrompt(null, TENANT_ID))
                .isNull();
    }

    @Test
    void readProjectPromptReturnsNullForNullTenant() {
        assertThat(provider.readProjectPrompt(PROJECT_ID, null))
                .isNull();
    }

    @Test
    void onlyProjectPromptSetWithPlatformBase() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureProjectPrompt(PROJECT_PROMPT);

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        assertThat(block.messages()).hasSize(2);
        assertThat(block.messages().getFirst().content()).isEqualTo(interactiveBase());
        assertThat(block.messages().getLast().role()).isEqualTo(LlmRole.USER);
        assertThat(block.messages().getLast().content()).contains(PROJECT_PROMPT);
    }

    @Test
    void assembleProjectPromptSkippedWhenNull() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, null, false);

        String expected = SystemPromptProvider.PLATFORM_BASE_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + TENANT_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + SystemPromptProvider.INTERACTIVE_GUIDANCE
                + SystemPromptProvider.SOURCE_SEPARATOR + MODEL_PROMPT;
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void projectPromptWithMultilineContent() {
        String multiline = "Line one.\nLine two.\nLine three.";
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureProjectPrompt(multiline);

        ContentBlock block = provider.provide(
                contextWithProjectNoChat(), 500);

        assertThat(block.messages().getLast().content())
                .contains(multiline);
    }

    @Test
    void projectPromptTenantIsolation() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureProjectPrompt(PROJECT_PROMPT);

        provider.provide(contextWithProjectNoChat(), 500);

        verify(projectRepository).findByIdAndTenantId(
                PROJECT_ID, TENANT_ID);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"append,true", "replace,false"})
    void serializedThreadModeSurvivesBudgetExclusions(String mode, boolean append) {
        configureAdminConfig(TENANT_PROMPT, mode);
        configureProjectPrompt(PROJECT_PROMPT);
        var props = new ContextEngineProperties(append, 8192, 512, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 1, 200, 3600);
        var assembler = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), java.util.List.of(), null);
        var skills = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
        var pipeline = new PromptPipeline(java.util.List.of(provider, new ToolBudgetEnforcementStage(props),
                skills, new ContextEnginePipelineStage(props, assembler), new FinalRequestValidationStage(assembler, skills)));
        var input = new ChatCompletionRequest(MODEL_ID, java.util.List.of(
                new MessageEntry(LlmRole.USER, "Question", null, null)), true, null, 512,
                java.util.List.of(new ToolDefinition("read_skill", "Unavailable", "{}")), null, null, null,
                new RequestMetadata(USER_ID, PROJECT_ID, "request"), java.util.Map.of("chat_id", CHAT_ID,
                PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true", PipelineRequestKeys.MODEL_PROMPT, MODEL_PROMPT,
                PipelineRequestKeys.THREAD_PROMPT, THREAD_OVERRIDE));
        var route = new ProviderRoute(null, TENANT_ID, "request");
        var result = pipeline.validateFinalRequest(pipeline.applyPreDispatch(input, route), route);
        var payload = mapper.readTree(new OpenAiAdapter(mapper).translateRequest(result, route));
        assertThat(payload.has("tools")).isFalse();
        assertThat(payload.toString()).doesNotContain("read_skill");
        var messages = payload.path("messages");
        assertThat(messages).hasSize(append ? 5 : 4);
        assertThat(messages.get(0).path("content").asString()).isEqualTo(append
                ? String.join("\n\n", SystemPromptProvider.PLATFORM_BASE_PROMPT, TENANT_PROMPT, SystemPromptProvider.INTERACTIVE_GUIDANCE, MODEL_PROMPT)
                : interactiveBase());
        if (append) assertThat(messages.get(2).path("content").asString()).contains(PROJECT_PROMPT);
        assertThat(messages.get(messages.size() - 2).path("content").asString()).contains(THREAD_OVERRIDE);
        assertThat(messages.get(messages.size() - 1).path("content").asString()).isEqualTo("Question");
    }

    @Test
    void requiredOrganizationPolicySurvivesReplace() {
        var cfg = mapper.createObjectNode().put("policy", "Mandatory").put("default", "Optional")
                .put("threadOverrideMode", "replace");
        when(adminConfigService.read(SystemPromptProvider.ADMIN_CONFIG_KEY)).thenReturn(Optional.of(cfg));
        configureThreadOverride(THREAD_OVERRIDE);
        var messages = provider.provide(context(), 500).messages();
        assertThat(messages.getFirst().content()).contains("Mandatory").doesNotContain("Optional");
        assertThat(messages.getLast().content()).contains(THREAD_OVERRIDE);
        assertThat(provider.composition(cfg, " ").inherit()).isTrue();
        assertThat(provider.composition(cfg, THREAD_OVERRIDE).inherit()).isFalse();
    }

    @Test
    void staticSourceLabelsMatchCompositionWithoutExposingText() {
        for (boolean append : java.util.List.of(true, false)) {
            for (String override : java.util.List.of("", "  ", THREAD_OVERRIDE)) {
                var plan = new InstructionPlan(append, override);
                var view = plan.describe("protected", TENANT_PROMPT, MODEL_PROMPT, "Software Engineering",
                        "private", PROJECT_PROMPT);
                assertThat(view.active()).contains("Platform", "Organization policy");
                assertThat(view.toString()).doesNotContain("protected", TENANT_PROMPT, MODEL_PROMPT, "private");
                assertThat(view.active().contains("Conversation")).isEqualTo(!override.isBlank());
                var inherited = java.util.List.of("Organization instructions", "Software Engineering",
                        "Personal instructions", "Project");
                var text = provider.assemble(TENANT_PROMPT, MODEL_PROMPT, override, append);
                if (append || override.isBlank()) {
                    assertThat(view.active()).containsAll(inherited);
                    assertThat(view.excluded()).isEmpty();
                    assertThat(text).contains(TENANT_PROMPT, MODEL_PROMPT);
                } else {
                    assertThat(view.excluded()).containsExactlyElementsOf(inherited);
                    assertThat(text).doesNotContain(TENANT_PROMPT, MODEL_PROMPT);
                }
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ai.evacortex.nyravio.model.PromptProfile.class)
    void profileAndConversationKeepTheirAuthorityAcrossProviders(ai.evacortex.nyravio.model.PromptProfile profile) {
        String question = switch (profile) {
            case GENERAL -> "What is a queue?";
            case RESEARCH -> "Compare the evidence for both proposals in depth.";
            case ENGINEERING -> "Audit the parser and return only the corrected Java source.";
            case WRITING -> "Edit the article and return plain Markdown.";
            case CREATIVE -> "Write a story told through letters.";
        };
        var config = mapper.createObjectNode().put("policy", "Required policy").put("default", "Team default")
                .put("threadOverrideMode", "append");
        when(adminConfigService.read(any())).thenReturn(Optional.of(config));
        var route = new ProviderRoute(null, TENANT_ID, "request");
        var skills = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
        for (boolean enabled : java.util.List.of(true, false)) {
            var props = new ContextEngineProperties(enabled, 8192, 512, 20, 5,
                    0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
            var asm = new ContextAssembler(props, new BudgetPlanner(props),
                    new TelemetryRingBuffer(200, 3600), java.util.List.of(), null);
            var pipeline = new PromptPipeline(java.util.List.of(provider, skills, new ContextEnginePipelineStage(props, asm),
                    new FinalRequestValidationStage(asm, skills)));
            var input = new ChatCompletionRequest(MODEL_ID, java.util.List.of(
                    new MessageEntry(LlmRole.USER, "Prior request", null, null),
                    new MessageEntry(LlmRole.ASSISTANT, "Prior answer", null, null),
                    new MessageEntry(LlmRole.USER, question, null, null)), true, null, 512,
                    java.util.List.of(), null, null, null, new RequestMetadata(USER_ID, null, "request"),
                    java.util.Map.of("chat_id", CHAT_ID, PipelineRequestKeys.MODEL_PROMPT, profile.preview().text(),
                            PipelineRequestKeys.THREAD_PROMPT, "Thread constraint"));
            var result = pipeline.validateFinalRequest(pipeline.applyPreDispatch(input, route), route);
            assertThat(pipeline.validateFinalRequest(result, route)).isEqualTo(result);
            for (var adapter : java.util.List.of(new OpenAiAdapter(mapper), new GoogleAdapter(mapper),
                    new AnthropicAdapter(mapper), new LocalAdapter(mapper))) {
                var wire = adapter.translateRequest(result, route);
                var body = mapper.readTree(wire);
                String policy = switch (adapter.providerType()) {
                    case GOOGLE -> body.at("/systemInstruction/parts/0/text").asString();
                    case ANTHROPIC -> body.path("system").asString();
                    default -> body.at("/messages/0/content").asString();
                };
                assertThat(policy).containsSubsequence(SystemPromptProvider.PLATFORM_BASE_PROMPT, "Required policy",
                        "Team default", SystemPromptProvider.INTERACTIVE_GUIDANCE, profile.preview().text())
                        .doesNotContain("Thread constraint", question);
                assertThat(wire).containsOnlyOnce("<antArtifact ").containsOnlyOnce("Required policy")
                        .containsSubsequence("Thread constraint", "Prior request", "Prior answer", question)
                        .doesNotContain("read_skill", "one value per label");
            }
        }
    }

    @Test
    void schemaConsumesInputBudgetAndExcludesCanvasWithoutReducingOutput() {
        var props = new ContextEngineProperties(true, 8192, 512, 20, 5,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var asm = new ContextAssembler(props, new BudgetPlanner(props),
                new TelemetryRingBuffer(200, 3600), java.util.List.of(), null);
        var skills = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
        var pipeline = new PromptPipeline(java.util.List.of(provider, skills, new ContextEnginePipelineStage(props, asm),
                new FinalRequestValidationStage(asm, skills)));
        var route = new ProviderRoute(null, TENANT_ID, "request");
        String schema = """
                {"type":"object","properties":{},"additionalProperties":false}
                """;
        var input = new ChatCompletionRequest(MODEL_ID,
                java.util.List.of(new MessageEntry(LlmRole.USER, "Return an empty object", null, null)),
                true, null, 512, java.util.List.of(), new ResponseFormatConstraint(ResponseFormatType.JSON_SCHEMA, schema),
                null, null, new RequestMetadata(USER_ID, null, "request")
                .withCapabilities(java.util.Set.of(ai.evacortex.nyravio.model.ModelCapability.STRUCTURED_OUTPUT_SCHEMA)),
                java.util.Map.of("chat_id", CHAT_ID));
        var result = pipeline.validateFinalRequest(pipeline.applyPreDispatch(input, route), route);
        assertThat(asm.inputBudget(result, route)).isLessThan(8192 - 512 - TokenEstimator.estimate(schema));
        assertThat(result.maxOutputTokens()).isEqualTo(512);
        var wire = new OpenAiAdapter(mapper).translateRequest(result, route);
        assertThat(wire).containsOnlyOnce("Return only JSON").doesNotContain("antArtifact", "read_skill", "Canvas", "nearby visuals");
        assertThat(mapper.readTree(wire).at("/response_format/json_schema/schema")).isEqualTo(mapper.readTree(schema));
    }

    @Test void inlineContractRequiresExplicitInteractiveMarkdownSupport() {
        var route = new ProviderRoute(null, TENANT_ID, "request");
        for (String mode : java.util.List.of("enabled", "legacy", "background", "structured")) {
            var input = new ChatCompletionRequest(MODEL_ID, java.util.List.of(
                    new MessageEntry(LlmRole.USER, "Question", null, null)), true, null, 512,
                    java.util.List.of(), mode.equals("structured")
                    ? new ResponseFormatConstraint(ResponseFormatType.JSON_OBJECT, null, true) : null,
                    null, null, new RequestMetadata(USER_ID, null, "request"),
                    mode.equals("legacy") ? java.util.Map.of() : java.util.Map.of("inline_visualizations", "true",
                    PipelineRequestKeys.BACKGROUND_TASK, Boolean.toString(mode.equals("background"))));
            var result = provider.preDispatch(input, route);
            for (var adapter : java.util.List.of(new OpenAiAdapter(mapper), new GoogleAdapter(mapper),
                    new AnthropicAdapter(mapper), new LocalAdapter(mapper))) {
                var wire = adapter.translateRequest(result, route);
                if (mode.equals("enabled")) assertThat(wire).containsOnlyOnce("```mermaid").containsOnlyOnce("```chart")
                        .contains("sequenceDiagram", "text-only", "Never invent values", "units and scale");
                else assertThat(wire).doesNotContain("```mermaid", "```chart");
            }
        }
    }
}
