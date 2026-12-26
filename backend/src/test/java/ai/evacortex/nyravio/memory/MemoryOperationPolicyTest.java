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
            MemoryModuleConfig.ConfigState.ACTIVE,
            true, true, 500, 10, 0.0, true,
            "instruction", "opening", "");

    private static MemoryModuleConfig disabled() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED,
                true, true, 500, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig suspended() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.SUSPENDED,
                false, false, 0, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withToolExposureOff() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                true, false, 500, 10, 0.0, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig withAutoInjectionOff() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE,
                false, true, 500, 10, 0.0, true,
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
            assertThat(result.reason()).contains("disabled");
        }

        @Test
        void deniedWhenModuleSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).contains("suspended");
        }

        @Test
        void deniedWhenToolExposureDisabled() {
            when(configResolver.resolve()).thenReturn(withToolExposureOff());
            assertThat(policy.checkToolRecall(TENANT, CONVERSATION).allowed()).isFalse();

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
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
        }

        @Test
        void deniedWhenConversationToggleUnreadable() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenThrow(new RuntimeException("db error"));

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void deniedWhenThreadNotFound() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.empty());

            PolicyDecision result = policy.checkAutoExtraction(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void deniedWithNullConversationId() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkAutoExtraction(TENANT, null);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void deniedWithBlankConversationId() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkAutoExtraction(TENANT, "   ");

            assertThat(result.allowed()).isFalse();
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
            assertThat(result.reason()).contains("disabled");
        }

        @Test
        void deniedWhenModuleSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
            assertThat(result.reason()).contains("suspended");
        }

        @Test
        void deniedWhenAutoInjectionDisabled() {
            when(configResolver.resolve()).thenReturn(withAutoInjectionOff());
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(mock(ChatThread.class)));
            assertThat(policy.checkToolRecall(TENANT, CONVERSATION).allowed()).isTrue();

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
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
        void allowedWhenConversationExtractionExplicitlyDisabled() {
            // Extraction OFF does NOT block recall (§5a)
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            ChatThread thread = mock(ChatThread.class);
            when(thread.isMemoryExtractionEnabled()).thenReturn(false);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void deniedWhenConversationToggleUnreadable() {
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenThrow(new RuntimeException("connection reset"));

            PolicyDecision result = policy.checkAutoRecall(TENANT, CONVERSATION);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void deniedWithNullConversationId() {
            // Null conversationId → UNREADABLE → blocks recall (fail-closed)
            when(configResolver.resolve()).thenReturn(ALL_ENABLED);

            PolicyDecision result = policy.checkAutoRecall(TENANT, null);

            assertThat(result.allowed()).isFalse();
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
        }

        @Test
        void deniedWhenModuleSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkManualCreate(TENANT);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void allowedWhenModuleActive() {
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
        }

        @Test
        void deniedWhenModuleSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkImport(TENANT);

            assertThat(result.allowed()).isFalse();
        }

        @Test
        void allowedWhenModuleActive() {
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
        }

        @Test
        void allowedWhenSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkManualEdit(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleActive() {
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
        }

        @Test
        void allowedWhenSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkManualForget(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleActive() {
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
        }

        @Test
        void allowedWhenSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkListView(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleActive() {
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
        }

        @Test
        void allowedWhenSuspended() {
            when(configResolver.resolve()).thenReturn(suspended());

            PolicyDecision result = policy.checkExport(TENANT);

            assertThat(result.allowed()).isTrue();
        }

        @Test
        void allowedWhenModuleActive() {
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
