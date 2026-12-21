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

import ai.evacortex.nyravio.chat.ChatTurnRequest;
import ai.evacortex.nyravio.chat.ChatTurnRequestRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Reconcile interrupted managed turns before the instance accepts new work. */
@Component
public class InterruptedChatTurnRecovery {
    private final TenantRepository tenants;
    private final ChatTurnRequestRepository operations;
    private final ManagedConversationHistoryService history;

    public InterruptedChatTurnRecovery(TenantRepository tenants,
                                       ChatTurnRequestRepository operations,
                                       ManagedConversationHistoryService history) {
        this.tenants = tenants;
        this.operations = operations;
        this.history = history;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void recover() {
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                for (ChatTurnRequest operation : operations.findAllByStatus("IN_PROGRESS")) {
                    history.finishTurn(operation.getId(), tenantId, operation.getOwnerId(), false);
                }
            } finally {
                TenantContext.clear();
            }
        }
    }
}
