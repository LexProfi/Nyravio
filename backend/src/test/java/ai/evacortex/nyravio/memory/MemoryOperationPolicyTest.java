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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryOperationPolicyTest {

    private static final String TENANT = "t1";

    private MemoryModuleConfigResolver configResolver;
    private ThreadRepository threadRepository;
    private MemoryOperationPolicy policy;

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        threadRepository = mock(ThreadRepository.class);
        policy = new MemoryOperationPolicy(configResolver, threadRepository);

        when(configResolver.resolve(TENANT)).thenReturn(enabledConfig());

        // Default: threads exist and have extraction enabled.
        ChatThread defaultThread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        defaultThread.setMemoryExtractionEnabled(true);
        when(threadRepository.findByIdAndTenantId(any(), any()))
                .thenReturn(Optional.of(defaultThread));
    }

    @Test
    void allowsWhenAllEnabled() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "conv-1");

        assertThat(result.allowed()).isTrue();
        assertThat(result.reason()).isNull();
        assertThat(result).isSameAs(MemoryOperationPolicy.PolicyResult.OK);
    }

    @Test
    void deniesWhenModuleDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "conv-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void deniesWhenToolExposureDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, false, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", ""));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "conv-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void deniesWhenPerChatExtractionDisabled() {
        ChatThread thread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        thread.setMemoryExtractionEnabled(false);
        when(threadRepository.findByIdAndTenantId("chat-1", TENANT))
                .thenReturn(Optional.of(thread));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "chat-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void allowsWhenPerChatExtractionEnabled() {
        ChatThread thread = new ChatThread(TENANT, "user-1", "title", null, null, null);
        thread.setMemoryExtractionEnabled(true);
        when(threadRepository.findByIdAndTenantId("chat-1", TENANT))
                .thenReturn(Optional.of(thread));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "chat-1");

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void deniesWhenChatNotFound_failClosed() {
        when(threadRepository.findByIdAndTenantId("unknown", TENANT))
                .thenReturn(Optional.empty());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "unknown");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void deniesWhenThreadLookupFails_failClosed() {
        when(threadRepository.findByIdAndTenantId(any(), any()))
                .thenThrow(new RuntimeException("DB error"));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "chat-err");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void deniesWhenConversationIdNull_failClosed() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, null);

        assertThat(result.allowed()).isFalse();
        verify(threadRepository, never()).findByIdAndTenantId(any(), any());
    }

    @Test
    void deniesWhenConversationIdBlank_failClosed() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkToolOperation(TENANT, "  ");

        assertThat(result.allowed()).isFalse();
        verify(threadRepository, never()).findByIdAndTenantId(any(), any());
    }

    @Test
    void checkManualOperation_allowsWhenEnabled() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualOperation(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkManualOperation_deniesWhenDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualOperation(TENANT);

        assertThat(result.allowed()).isFalse();
    }

    @Test
    void checkManualOperation_allowsWhenToolExposureDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, false, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", ""));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualOperation(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkImportPermission_allowsWhenEnabled() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkImportPermission(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkImportPermission_deniesWhenDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkImportPermission(TENANT);

        assertThat(result.allowed()).isFalse();
    }

    @Test
    void checkExportPermission_alwaysAllowed() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkExportPermission(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkExportPermission_deniedWhenDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkExportPermission(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    // ── SUSPENDED state tests ──────────────────────────────────────────

    @Test
    void suspended_deniesAutoExtraction() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoExtraction(TENANT, "conv-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("suspended");
    }

    @Test
    void suspended_deniesAutoRecall() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoRecall(TENANT, "conv-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("suspended");
    }

    @Test
    void suspended_deniesManualCreate() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualCreate(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("suspended");
    }

    @Test
    void suspended_allowsManualEdit() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualEdit(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void suspended_allowsManualForget() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualForget(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void suspended_allowsListView() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkListView(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void suspended_allowsExport() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkExport(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void suspended_deniesImport() {
        when(configResolver.resolve(TENANT)).thenReturn(suspendedConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkImport(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("suspended");
    }

    // ── EXPLICITLY_DISABLED denies all ──────────────────────────────────

    @Test
    void disabled_deniesManualEdit() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualEdit(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void disabled_deniesManualForget() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualForget(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void disabled_deniesListView() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkListView(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    @Test
    void disabled_deniesExport() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkExport(TENANT);

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("disabled");
    }

    // ── Conversation toggle blocks BOTH extraction AND recall ───────────

    @Test
    void conversationToggleError_blocksAutoRecall() {
        when(threadRepository.findByIdAndTenantId("chat-err", TENANT))
                .thenThrow(new RuntimeException("DB error"));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoRecall(TENANT, "chat-err");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("unreadable");
    }

    @Test
    void conversationNotFound_blocksAutoRecall() {
        when(threadRepository.findByIdAndTenantId("unknown", TENANT))
                .thenReturn(Optional.empty());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoRecall(TENANT, "unknown");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("unreadable");
    }

    // ── New method tests (non-deprecated) ───────────────────────────────

    @Test
    void checkAutoExtraction_allowsWhenAllEnabled() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoExtraction(TENANT, "conv-1");

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkAutoRecall_allowsWhenAllEnabled() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoRecall(TENANT, "conv-1");

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkAutoRecall_deniesWhenAutoInjectionDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, false, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", ""));

        MemoryOperationPolicy.PolicyResult result =
                policy.checkAutoRecall(TENANT, "conv-1");

        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).containsIgnoringCase("injection");
    }

    @Test
    void checkManualCreate_allowsWhenActive() {
        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualCreate(TENANT);

        assertThat(result.allowed()).isTrue();
    }

    @Test
    void checkManualCreate_deniesWhenDisabled() {
        when(configResolver.resolve(TENANT)).thenReturn(disabledConfig());

        MemoryOperationPolicy.PolicyResult result =
                policy.checkManualCreate(TENANT);

        assertThat(result.allowed()).isFalse();
    }

    private static MemoryModuleConfig enabledConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig disabledConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED, true, true, 500, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", "");
    }

    private static MemoryModuleConfig suspendedConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.SUSPENDED, false, false, 0, 10, 0.2, 1.5, 0.92, 120, 300, 300, 500, true,
                "instruction", "opening", "");
    }
}
