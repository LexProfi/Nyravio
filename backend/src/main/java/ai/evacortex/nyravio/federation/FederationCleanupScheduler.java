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

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class FederationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(FederationCleanupScheduler.class);
    private static final long CLEANUP_INTERVAL_MS = 3_600_000L;

    private final SsoStateRepository stateRepository;

    public FederationCleanupScheduler(SsoStateRepository stateRepository) {
        this.stateRepository = stateRepository;
    }

    @Transactional
    @Scheduled(fixedRate = CLEANUP_INTERVAL_MS)
    public void purgeExpiredSsoStates() {
        int deleted = stateRepository.deleteExpiredBefore(Instant.now());
        if (deleted > 0) {
            log.info("Purged {} expired SSO state entries", deleted);
        }
    }
}
