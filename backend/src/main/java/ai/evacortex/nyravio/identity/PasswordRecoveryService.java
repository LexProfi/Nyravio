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
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.notification.NotificationService;
import ai.evacortex.nyravio.tenant.ActiveTenantResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class PasswordRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(PasswordRecoveryService.class);
    private final ActiveTenantResolver tenants;
    private final PasswordResetService resets;
    private final NotificationService notifications;
    private final AuditService audit;

    PasswordRecoveryService(ActiveTenantResolver tenants, PasswordResetService resets,
                            NotificationService notifications, AuditService audit) {
        this.tenants = tenants;
        this.resets = resets;
        this.notifications = notifications;
        this.audit = audit;
    }

    void request(String email, String tenantHeader, String address) {
        String tenant = tenants.fromHeader(tenantHeader);
        if (!notifications.isAvailable()) {
            log.warn("Password reset requested but notification service is unavailable");
            return;
        }
        resets.requestReset(email, tenant);
        record(tenant, AuditAction.PASSWORD_RESET_REQUESTED, address);
    }

    void confirm(String token, String password, String tenantHeader, String address) {
        String tenant = tenants.fromHeader(tenantHeader);
        // Handle rejection outside the transactional proxy to preserve rollback
        // without disclosing token validity to the caller.
        try {
            resets.confirmReset(token, password, tenant);
        } catch (InvalidResetTokenException rejected) {
            log.debug("Password reset confirmation rejected");
            return;
        }
        record(tenant, AuditAction.PASSWORD_RESET_CONFIRMED, address);
    }

    private void record(String tenant, AuditAction action, String address) {
        audit.record(AuditEntry.builder(tenant, action, AuditResourceType.USER)
                .sourceAddress(address).build());
    }
}
