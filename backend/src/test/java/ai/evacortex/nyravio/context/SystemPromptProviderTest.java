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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class SystemPromptProviderTest {

    private static final String TENANT_ID = "test-tenant";
    private static final String USER_ID = "user-1";
    private static final String MODEL_ID = "gpt-4o";
    private static final String CHAT_ID = "chat-1";
    private static final String TENANT_PROMPT = "You serve Acme Corp.";
    private static final String MODEL_PROMPT = "You are a code reviewer.";
    private static final String THREAD_OVERRIDE = "Be brief and casual.";

    private final ObjectMapper mapper = new ObjectMapper();
    private AdminConfigService adminConfigService;
    private ModelRepository modelRepository;
    private ThreadRepository threadRepository;
    private SystemPromptProvider provider;

    @BeforeEach
    void setUp() {
        adminConfigService = mock(AdminConfigService.class);
        modelRepository = mock(ModelRepository.class);
        threadRepository = mock(ThreadRepository.class);
        provider = new SystemPromptProvider(
                adminConfigService, modelRepository, threadRepository);
    }

    private AssemblyContext context() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, null, "corr-1",
                MODEL_ID, 128_000, 4096, CHAT_ID);
    }

    private AssemblyContext contextWithoutChat() {
        return new AssemblyContext(
                TENANT_ID, USER_ID, null, "corr-1",
                MODEL_ID, 128_000, 4096, null);
    }

    private AssemblyContext contextWithoutUser() {
        return new AssemblyContext(
                TENANT_ID, null, null, "corr-1",
                MODEL_ID, 128_000, 4096, CHAT_ID);
    }

    private AssemblyContext minimalContext() {
        return new AssemblyContext(
                null, null, null, null,
                null, 128_000, 4096, null);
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
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT_ID, MODEL_ID))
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
    void targetClassIsBaseInstructions() {
        assertThat(provider.targetClass())
                .isEqualTo(ContentClass.BASE_INSTRUCTIONS);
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
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void tenantDefaultPromptAppended() {
        configureAdminConfig(TENANT_PROMPT, null);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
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

        String content = block.messages().getFirst().content();
        assertThat(content)
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void blankTenantPromptIsSkipped() {
        configureAdminConfig("   ", null);

        ContentBlock block = provider.provide(context(), 500);

        String content = block.messages().getFirst().content();
        assertThat(content)
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void missingAdminConfigReturnsOnlyPlatformPrompt() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void modelNotFoundIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        any(), any()))
                .thenReturn(Optional.empty());

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void modelWithNullCustomPromptIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        RegisteredModel model = new RegisteredModel(
                TENANT_ID, "owner", "Model", MODEL_ID);
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        TENANT_ID, MODEL_ID))
                .thenReturn(Optional.of(model));

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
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
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void threadWithBlankOverrideIsSkipped() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        configureThreadOverride("   ");

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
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
    void adminConfigExceptionDoesNotPropagate() {
        when(adminConfigService.read(any()))
                .thenThrow(new RuntimeException("DB down"));

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void modelRepositoryExceptionDoesNotPropagate() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(modelRepository
                .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                        any(), any()))
                .thenThrow(new RuntimeException("DB down"));

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void threadRepositoryExceptionDoesNotPropagate() {
        when(adminConfigService.read(any()))
                .thenReturn(Optional.empty());
        when(threadRepository.findByIdAndTenantIdAndOwnerId(
                any(), any(), any()))
                .thenThrow(new RuntimeException("DB down"));

        ContentBlock block = provider.provide(context(), 500);

        assertThat(block.included()).isTrue();
        assertThat(block.messages().getFirst().content())
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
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
                .isEqualTo(SystemPromptProvider.PLATFORM_BASE_PROMPT);
    }

    @Test
    void assembleMethodConcatenatesAllSources() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, null, false);

        String expected = SystemPromptProvider.PLATFORM_BASE_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + TENANT_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + MODEL_PROMPT;
        assertThat(result).isEqualTo(expected);
    }

    @Test
    void assembleMethodReplaceModePlatformPlusOverride() {
        String result = provider.assemble(
                TENANT_PROMPT, MODEL_PROMPT, THREAD_OVERRIDE, false);

        String expected = SystemPromptProvider.PLATFORM_BASE_PROMPT
                + SystemPromptProvider.SOURCE_SEPARATOR + THREAD_OVERRIDE;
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
                .contains(THREAD_OVERRIDE);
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
    void isAppendModeReturnsFalseByDefault() {
        assertThat(provider.isAppendMode(null)).isFalse();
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
        assertThat(provider.readModelPrompt(null, MODEL_ID)).isNull();
    }

    @Test
    void readModelPromptReturnsNullForNullModel() {
        assertThat(provider.readModelPrompt(TENANT_ID, null)).isNull();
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
                "tenant", "model", "override", false);

        assertThat(result).contains(
                SystemPromptProvider.PLATFORM_BASE_PROMPT);
        assertThat(result).contains("override");
        assertThat(result).doesNotContain("tenant");
        assertThat(result).doesNotContain("model");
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
}
