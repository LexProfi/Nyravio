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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class TokenRevocationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationCleanupScheduler.class);

    private final TokenRevocationRepository repository;
    private final TenantRepository tenants;

    public TokenRevocationCleanupScheduler(TokenRevocationRepository repository,
                                           TenantRepository tenants) {
        this.repository = repository;
        this.tenants = tenants;
    }

    @Scheduled(fixedDelayString = "${nyravio.identity.revocation-cleanup-interval-ms:3600000}")
    public void purgeExpired() {
        Instant cutoff = Instant.now();
        for (String tenantId : tenants.findIdsByStatus(TenantStatus.ACTIVE)) {
            TenantContext.set(tenantId);
            try {
                int deleted = repository.deleteExpiredBefore(cutoff);
                if (deleted > 0) {
                    log.info("Purged {} expired token revocation entries for tenant {}", deleted,
                            tenantId);
                }
            } catch (Exception e) {
                log.warn("Token revocation cleanup failed for tenant {}", tenantId, e);
            } finally {
                TenantContext.clear();
            }
        }
    }
}
