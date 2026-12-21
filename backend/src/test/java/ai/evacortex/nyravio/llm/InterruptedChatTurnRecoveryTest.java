/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatTurnRequest;
import ai.evacortex.nyravio.chat.ChatTurnRequestRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InterruptedChatTurnRecoveryTest {

    @Test
    void failsInterruptedTurnsInEachPhysicalTenant() {
        TenantRepository tenants = mock(TenantRepository.class);
        ChatTurnRequestRepository operations = mock(ChatTurnRequestRepository.class);
        ManagedConversationHistoryService history = mock(ManagedConversationHistoryService.class);
        ChatTurnRequest first = mock(ChatTurnRequest.class);
        ChatTurnRequest second = mock(ChatTurnRequest.class);
        when(tenants.findIdsByStatus(TenantStatus.ACTIVE)).thenReturn(List.of("a", "b"));
        when(first.getId()).thenReturn("request-a");
        when(first.getOwnerId()).thenReturn("owner-a");
        when(second.getId()).thenReturn("request-b");
        when(second.getOwnerId()).thenReturn("owner-b");
        when(operations.findAllByStatus("IN_PROGRESS"))
                .thenAnswer(invocation -> List.of(
                        "a".equals(TenantContext.require()) ? first : second));
        List<String> observed = new ArrayList<>();
        doAnswer(invocation -> {
            observed.add(TenantContext.require() + ":" + invocation.getArgument(0));
            return null;
        }).when(history).finishTurn(anyString(), anyString(), anyString(), anyBoolean());

        new InterruptedChatTurnRecovery(tenants, operations, history).recover();

        assertEquals(List.of("a:request-a", "b:request-b"), observed);
        assertThrows(IllegalStateException.class, TenantContext::require);
    }

    @Test
    void clearsTenantWhenRecoveryFails() {
        TenantRepository tenants = mock(TenantRepository.class);
        ChatTurnRequestRepository operations = mock(ChatTurnRequestRepository.class);
        when(tenants.findIdsByStatus(TenantStatus.ACTIVE)).thenReturn(List.of("a"));
        when(operations.findAllByStatus("IN_PROGRESS")).thenThrow(new IllegalStateException("unavailable"));

        var recovery = new InterruptedChatTurnRecovery(tenants, operations, mock(ManagedConversationHistoryService.class));
        assertThrows(IllegalStateException.class, recovery::recover);
        assertThrows(IllegalStateException.class, TenantContext::require);
    }
}
