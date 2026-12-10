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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy.PolicyDecision;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MemoryOperationPolicyTest {

    private static final String TENANT = "tenant-1";
    private static final String CONVERSATION = "conv-42";

    private MemoryModuleConfigResolver configResolver;
    private ThreadRepository threadRepository;
    private MemoryOperationPolicy policy;

    /** Fully-permissive baseline configuration. */
    private static final MemoryModuleConfig ALL_ENABLED = new MemoryModuleConfig(
            true, true, true, 500, 10, 0.0, true,
            "instruction", "opening", "");

    private static MemoryModuleConfig disabled() {
        return new MemoryModuleConfig(
                false, true, true, 500, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withToolExposureOff() {
        return new MemoryModuleConfig(
                true, true, false, 500, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withAutoInjectionOff() {
        return new MemoryModuleConfig(
                true, false, true, 500, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withZeroQuota() {
        return new MemoryModuleConfig(
                true, true, true, 0, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withPerConversationDefaultOff() {
        return new MemoryModuleConfig(
                true, true, true, 500, 10, 0.0, false,
                "instruction", "opening", "");
    }

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        threadRepository = mock(ThreadRepository.class);
        policy = new MemoryOperationPolicy(configResolver, threadRepository);
    }

    // ---------------------------------------------------------------
    // checkAutoExtraction
    // ---------------------------------------------------------------

    @Nested
    class CheckAutoExtraction {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void deniedWhenToolExposureDisabled() {
            when(configResolver.resolve()).thenReturn(withToolExposureOff());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("tool_exposure_disabled");
        }

        @Test
        void deniedWhenMaxFactsPerUserZero() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("safety_config_suspended");
        }

        @Test
        void allowedWhenConversationExtractionEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            ChatThread thread = mock(ChatThread.class);
            when(thread.isMemoryExtractionEnabled()).thenReturn(true);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void deniedWhenConversationExtractionDisabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            ChatThread thread = mock(ChatThread.class);
            when(thread.isMemoryExtractionEnabled()).thenReturn(false);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_extraction_disabled");
        }

        @Test
        void deniedWhenConversationToggleUnreadable() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenThrow(new RuntimeException("db error"));

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_toggle_unreadable");
        }

        @Test
        void allowedWhenThreadNotFoundDefaultsToAllow() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.empty());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWithNullConversationIdWhenDefaultEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkAutoExtraction(TENANT, null);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void deniedWithNullConversationIdWhenDefaultDisabled() {
            when(configResolver.resolve()).thenReturn(withPerConversationDefaultOff());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, null);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("no_conversation_context");
        }

        @Test
        void deniedWithBlankConversationIdWhenDefaultDisabled() {
            when(configResolver.resolve()).thenReturn(withPerConversationDefaultOff());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, "   ");

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("no_conversation_context");
        }
    }

    // ---------------------------------------------------------------
    // checkAutoRecall
    // ---------------------------------------------------------------

    @Nested
    class CheckAutoRecall {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void deniedWhenAutoInjectionDisabled() {
            when(configResolver.resolve()).thenReturn(withAutoInjectionOff());

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("auto_injection_disabled");
        }

        @Test
        void allowedWhenConversationExtractionEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            ChatThread thread = mock(ChatThread.class);
            when(thread.isMemoryExtractionEnabled()).thenReturn(true);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void deniedWhenConversationExtractionDisabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            ChatThread thread = mock(ChatThread.class);
            when(thread.isMemoryExtractionEnabled()).thenReturn(false);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_extraction_disabled");
        }

        @Test
        void deniedWhenConversationToggleUnreadable() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenThrow(new RuntimeException("connection reset"));

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_toggle_unreadable");
        }

        @Test
        void allowedWithNullConversationIdWhenDefaultEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkAutoRecall(TENANT, null);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void deniedWithNullConversationIdWhenDefaultDisabled() {
            when(configResolver.resolve()).thenReturn(withPerConversationDefaultOff());

            PolicyDecision result = policy.checkAutoRecall(TENANT, null);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("no_conversation_context");
        }
    }

    // ---------------------------------------------------------------
    // checkManualCreate
    // ---------------------------------------------------------------

    @Nested
    class CheckManualCreate {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkManualCreate(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void deniedWhenMaxFactsPerUserZero() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkManualCreate(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("safety_config_suspended");
        }

        @Test
        void allowedWhenModuleEnabledAndQuotaPositive() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkManualCreate(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // checkImport
    // ---------------------------------------------------------------

    @Nested
    class CheckImport {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkImport(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void deniedWhenMaxFactsPerUserZero() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkImport(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("safety_config_suspended");
        }

        @Test
        void allowedWhenModuleEnabledAndQuotaPositive() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkImport(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // checkManualEdit
    // ---------------------------------------------------------------

    @Nested
    class CheckManualEdit {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkManualEdit(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void allowedEvenWhenSafetySuspended() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkManualEdit(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkManualEdit(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // checkManualForget
    // ---------------------------------------------------------------

    @Nested
    class CheckManualForget {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkManualForget(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void allowedEvenWhenSafetySuspended() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkManualForget(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkManualForget(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // checkListView
    // ---------------------------------------------------------------

    @Nested
    class CheckListView {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkListView(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void allowedEvenWhenSafetySuspended() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkListView(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkListView(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // checkExport
    // ---------------------------------------------------------------

    @Nested
    class CheckExport {

        @Test
        void deniedWhenModuleDisabled() {
            when(configResolver.resolve()).thenReturn(disabled());

            PolicyDecision result = policy.checkExport(TENANT);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).isEqualTo("memory_module_disabled");
        }

        @Test
        void allowedEvenWhenSafetySuspended() {
            when(configResolver.resolve()).thenReturn(withZeroQuota());

            PolicyDecision result = policy.checkExport(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleEnabled() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkExport(TENANT);

            assertThat(result.allowed()).isTrue();
        }
    }

    // ---------------------------------------------------------------
    // resolveConfig
    // ---------------------------------------------------------------

    @Nested
    class ResolveConfig {

        @Test
        void delegatesToConfigResolver() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            MemoryModuleConfig result = policy.resolveConfig();

            assertThat(result).isSameAs(ALL_ENABLED);
        }

        @Test
        void returnsDisabledConfigWhenResolverReturnsDisabled() {
            MemoryModuleConfig disabledConfig = disabled();
            when(configResolver.resolve()).thenReturn(disabledConfig);

            MemoryModuleConfig result = policy.resolveConfig();

            assertThat(result).isSameAs(disabledConfig);
            assertThat(result.enabled()).isFalse();
        }
    }
}
