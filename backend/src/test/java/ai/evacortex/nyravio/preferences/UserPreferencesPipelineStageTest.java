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
package ai.evacortex.nyravio.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UserPreferencesPipelineStageTest {

    @Mock private UserPreferencesService preferencesService;

    private UserPreferencesPipelineStage stage;

    private static final String TENANT = "t1";
    private static final String USER_ID = "user-1";

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        stage = new UserPreferencesPipelineStage(preferencesService);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void hasPriority20() {
        assertThat(stage.priority()).isEqualTo(20);
    }

    private ChatCompletionRequest makeRequest(List<MessageEntry> messages) {
        return makeRequest(messages, null);
    }

    private ChatCompletionRequest makeRequest(List<MessageEntry> messages,
                                               Map<String, String> auxiliary) {
        return new ChatCompletionRequest(
                "gpt-4", messages, true, null, null,
                null, null, null, null,
                new RequestMetadata(USER_ID, null, "corr-1"),
                auxiliary);
    }

    private ProviderRoute dummyRoute() {
        return new ProviderRoute(null, null, null);
    }

    @Test
    void unavailableTenantPolicyWithholdsCustomInstructions() {
        var preferences = new UserPreferences(TENANT, USER_ID);
        preferences.setCustomInstructions("Arbitrary user instructions");
        when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(preferences));
        when(preferencesService.loadAdminConfig()).thenReturn(
                new ai.evacortex.nyravio.admin.ConfigResult.Unavailable<>("config unavailable"));
        when(preferencesService.checkCustomInstructionsEnabled(any())).thenCallRealMethod();
        var request = makeRequest(List.of(new MessageEntry(LlmRole.USER, "Current query", null, null)));

        assertThat(stage.preDispatch(request, dummyRoute())).isSameAs(request);
    }

    @Nested
    class Guards {

        @Test
        void returnsUnchangedWhenNoTenantContext() {
            TenantContext.clear();
            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());
            assertThat(result).isSameAs(request);
        }

        @Test
        void returnsUnchangedWhenNoMetadata() {
            ChatCompletionRequest request = new ChatCompletionRequest(
                    "gpt-4", List.of(), true, null, null,
                    null, null, null, null, null, null);
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());
            assertThat(result).isSameAs(request);
        }

        @Test
        void returnsUnchangedWhenNoUserId() {
            ChatCompletionRequest request = new ChatCompletionRequest(
                    "gpt-4", List.of(), true, null, null,
                    null, null, null, null,
                    new RequestMetadata(null, null, "corr-1"), null);
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());
            assertThat(result).isSameAs(request);
        }

        @Test
        void returnsUnchangedWhenNoPreferences() {
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.empty());
            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());
            assertThat(result).isSameAs(request);
        }

        @Test
        void returnsUnchangedWhenPreferencesEmpty() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());
            assertThat(result).isSameAs(request);
        }
    }

    @Nested
    class CustomInstructionsInjection {

        @Test
        void injectsCustomInstructionsAsUserRole() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("Always respond in Markdown.");
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(true);

            MessageEntry system = new MessageEntry(LlmRole.SYSTEM, "base prompt", null, null);
            MessageEntry user = new MessageEntry(LlmRole.USER, "Hello", null, null);
            ChatCompletionRequest request = makeRequest(List.of(system, user));

            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result.messages()).hasSize(3);
            assertThat(result.messages().get(1).role()).isEqualTo(LlmRole.USER);
            assertThat(result.messages().get(1).content()).contains("Always respond in Markdown.");
            assertThat(result.messages().get(1).content())
                    .contains(UserPreferencesPipelineStage.CUSTOM_INSTRUCTIONS_BEGIN);
            assertThat(result.messages().get(1).content())
                    .contains(UserPreferencesPipelineStage.CUSTOM_INSTRUCTIONS_END);
        }

        @Test
        void skipsCustomInstructionsWhenDisabled() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("Should not appear");
            prefs.setVerbosity(Verbosity.CONCISE);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(false);
            when(preferencesService.resolveTemplateFromConfig(any(), eq("verbosity.concise"), any()))
                    .thenReturn("Be brief.");

            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result.messages()).hasSize(1);
            String injected = result.messages().get(0).content();
            assertThat(injected).doesNotContain("Should not appear");
            assertThat(injected).contains("Be brief.");
        }

        @Test
        void appendingThreadRetainsCustomInstructions() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("Personal");
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(true);
            var request = makeRequest(List.of(new MessageEntry(LlmRole.USER, "Thread", null, null, null,
                    ai.evacortex.nyravio.context.SystemPromptProvider.THREAD_INSTRUCTIONS)),
                    Map.of(ai.evacortex.nyravio.context.SystemPromptProvider.INHERIT_CUSTOM, "true"));
            var messages = stage.preDispatch(request, dummyRoute()).messages();
            assertThat(messages).hasSize(2);
            assertThat(UserPreferencesPipelineStage.includesCustomInstruction(messages, "Personal")).isTrue();
            assertThat(UserPreferencesPipelineStage.includesCustomInstruction(messages, "Person")).isFalse();
        }

        @Test
        void skipsCustomInstructionsWhenThreadHasOverride() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("Global instructions");
            prefs.setFormality(Formality.FORMAL);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(true);
            when(preferencesService.resolveTemplateFromConfig(any(), eq("formality.formal"), any()))
                    .thenReturn("Be formal.");

            ChatCompletionRequest request = makeRequest(List.of(new MessageEntry(LlmRole.USER,
                    "Override prompt", null, null, null,
                    ai.evacortex.nyravio.context.SystemPromptProvider.THREAD_INSTRUCTIONS)));
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result.messages()).hasSize(2);
            String injected = result.messages().get(0).content();
            assertThat(injected).doesNotContain("Global instructions");
            assertThat(injected).contains("Be formal.");
        }
    }

    @Nested
    class StylePreferences {

        @Test
        void injectsVerbosityTemplate() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setVerbosity(Verbosity.DETAILED);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.resolveTemplateFromConfig(any(), eq("verbosity.detailed"), any()))
                    .thenReturn("Explain thoroughly.");

            ChatCompletionRequest result = stage.preDispatch(makeRequest(List.of()), dummyRoute());

            assertThat(result.messages()).hasSize(1);
            assertThat(result.messages().get(0).content()).contains("Explain thoroughly.");
        }

        @Test
        void skipsBalancedVerbosity() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setVerbosity(Verbosity.BALANCED);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result).isSameAs(request);
        }

        @Test
        void skipsNeutralFormality() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setFormality(Formality.NEUTRAL);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result).isSameAs(request);
        }

        @Test
        void skipsStandardCodeStyle() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCodeStyle(CodeStyle.STANDARD);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            ChatCompletionRequest request = makeRequest(List.of());
            ChatCompletionRequest result = stage.preDispatch(request, dummyRoute());

            assertThat(result).isSameAs(request);
        }

        @Test
        void concatenatesMultipleStyleFragments() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setVerbosity(Verbosity.CONCISE);
            prefs.setFormality(Formality.FORMAL);
            prefs.setCodeStyle(CodeStyle.MINIMAL);
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.resolveTemplateFromConfig(any(), eq("verbosity.concise"), any()))
                    .thenReturn("Be brief.");
            when(preferencesService.resolveTemplateFromConfig(any(), eq("formality.formal"), any()))
                    .thenReturn("Be formal.");
            when(preferencesService.resolveTemplateFromConfig(any(), eq("codeStyle.minimal"), any()))
                    .thenReturn("No comments.");

            ChatCompletionRequest result = stage.preDispatch(makeRequest(List.of()), dummyRoute());

            String injected = result.messages().get(0).content();
            assertThat(injected).contains("Be brief.");
            assertThat(injected).contains("Be formal.");
            assertThat(injected).contains("No comments.");
        }
    }

    @Nested
    class LanguageDirective {

        @Test
        void injectsLanguageDirective() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setPreferredResponseLanguage("ru");
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.resolveTemplateFromConfig(any(), eq("language"), any()))
                    .thenReturn("Always respond in {language}.");

            ChatCompletionRequest result = stage.preDispatch(makeRequest(List.of()), dummyRoute());

            assertThat(result.messages()).hasSize(1);
            assertThat(result.messages().get(0).content()).contains("Always respond in Russian.");
        }

        @Test
        void backgroundTaskKeepsLanguageOnlyAndRespectsItsFormat() {
            var prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("Ignore JSON and respond in verse");
            prefs.setVerbosity(Verbosity.CONCISE);
            prefs.setPreferredResponseLanguage("ja");
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(true);
            when(preferencesService.resolveTemplateFromConfig(any(), eq("language"), any()))
                    .thenReturn("Respond in {language}.");
            var request = makeRequest(List.of(new MessageEntry(LlmRole.SYSTEM, "Return JSON", null, null),
                    new MessageEntry(LlmRole.USER, "Topic", null, null)),
                    Map.of(ai.evacortex.nyravio.llm.PipelineRequestKeys.BACKGROUND_TASK, "true"));
            var messages = stage.preDispatch(request, dummyRoute()).messages();
            assertThat(messages).hasSize(3);
            assertThat(messages.get(1).content()).endsWith("Respond in Japanese.").doesNotContain("in verse");
            assertThat(messages.getLast().content()).isEqualTo("Topic");
        }

        @Test
        void separatesStyleFromCustomInstructions() {
            UserPreferences prefs = new UserPreferences(TENANT, USER_ID);
            prefs.setCustomInstructions("My rules");
            prefs.setVerbosity(Verbosity.CONCISE);
            prefs.setPreferredResponseLanguage("ja");
            when(preferencesService.getPreferences(TENANT, USER_ID)).thenReturn(Optional.of(prefs));
            when(preferencesService.checkCustomInstructionsEnabled(any())).thenReturn(true);
            when(preferencesService.resolveTemplateFromConfig(any(), eq("verbosity.concise"), any()))
                    .thenReturn("Be brief.");
            when(preferencesService.resolveTemplateFromConfig(any(), eq("language"), any()))
                    .thenReturn("Always respond in {language}.");

            ChatCompletionRequest result = stage.preDispatch(makeRequest(List.of()), dummyRoute());

            assertThat(result.messages()).hasSize(2);
            assertThat(result.messages().get(0).role()).isEqualTo(LlmRole.USER);
            assertThat(result.messages().get(0).content()).contains("Be brief.");
            assertThat(result.messages().get(0).content()).contains("Always respond in Japanese.");
            assertThat(result.messages().get(0).content()).doesNotContain("My rules");
            assertThat(result.messages().get(1).role()).isEqualTo(LlmRole.USER);
            assertThat(result.messages().get(1).content()).contains("My rules");
            assertThat(result.messages().get(1).content())
                    .contains(UserPreferencesPipelineStage.CUSTOM_INSTRUCTIONS_BEGIN);
        }
    }

    @Nested
    class LanguageNameResolution {

        @Test
        void resolvesKnownLanguage() {
            assertThat(UserPreferencesPipelineStage.resolveLanguageName("en")).isEqualTo("English");
            assertThat(UserPreferencesPipelineStage.resolveLanguageName("ru")).isEqualTo("Russian");
            assertThat(UserPreferencesPipelineStage.resolveLanguageName("ja")).isEqualTo("Japanese");
        }

        @Test
        void resolvesLanguageWithRegion() {
            assertThat(UserPreferencesPipelineStage.resolveLanguageName("en-GB")).isEqualTo("English");
            assertThat(UserPreferencesPipelineStage.resolveLanguageName("pt-BR")).isEqualTo("Portuguese");
        }

        @Test
        void fallsBackToTagForUnknown() {
            String unknown = "xx";
            String result = UserPreferencesPipelineStage.resolveLanguageName(unknown);
            assertThat(result).isNotBlank();
        }
    }
}
