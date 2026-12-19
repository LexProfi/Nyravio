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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class FederationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(FederationCleanupScheduler.class);
    private static final long CLEANUP_INTERVAL_MS = 3_600_000L;

    private final SsoStateRepository stateRepository;
    private final TenantRepository tenants;

    public FederationCleanupScheduler(SsoStateRepository stateRepository, TenantRepository tenants) {
        this.stateRepository = stateRepository;
        this.tenants = tenants;
    }

    @Scheduled(fixedRate = CLEANUP_INTERVAL_MS)
    public void purgeExpiredSsoStates() {
        Instant cutoff = Instant.now();
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                int deleted = stateRepository.deleteExpiredBefore(cutoff);
                if (deleted > 0) {
                    log.info("Purged {} expired SSO state entries for tenant {}", deleted, tenantId);
                }
            } finally {
                TenantContext.clear();
            }
        }
    }
}
