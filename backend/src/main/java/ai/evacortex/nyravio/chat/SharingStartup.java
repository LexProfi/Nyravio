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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** A deployment-wide disable must also revoke links durably before serving traffic. */
@Component
final class SharingStartup implements ApplicationRunner {
    private final ai.evacortex.nyravio.audit.SharingAudit audit;
    private final ChatProperties settings;
    private final TenantRepository tenants;
    private final SharingService sharing;

    SharingStartup(ChatProperties settings, TenantRepository tenants, SharingService sharing, ai.evacortex.nyravio.audit.SharingAudit audit) {
        this.audit = audit;
        this.settings = settings;
        this.tenants = tenants;
        this.sharing = sharing;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (settings.shareEnabled()) return;
        for (var tenant : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenant);
            try {
                sharing.terminate(tenant, null, null, null);
            } finally {
                TenantContext.clear();
            }
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void recover() {
        var prior = TenantContext.get();
        for (var tenant : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenant);
            try {
                audit.recover(tenant);
            } catch (org.springframework.dao.DataAccessException unavailable) {
                org.slf4j.LoggerFactory.getLogger(SharingStartup.class).warn("Sharing audit recovery deferred");
            } finally {
                if (prior == null) TenantContext.clear();
                else TenantContext.set(prior);
            }
        }
    }
}
