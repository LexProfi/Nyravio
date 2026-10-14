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

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Periodically purges expired token revocation entries per spec §3.9.
 * Entries whose {@code expiresAt} has passed are no longer needed because
 * the token would be rejected on expiration grounds anyway.
 */
@Component
public class TokenRevocationCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationCleanupScheduler.class);

    private final TokenRevocationRepository repository;

    public TokenRevocationCleanupScheduler(TokenRevocationRepository repository) {
        this.repository = repository;
    }

    @Scheduled(fixedDelayString = "${nyravio.identity.revocation-cleanup-interval-ms:3600000}")
    @Transactional
    public void purgeExpired() {
        int deleted = repository.deleteExpiredBefore(Instant.now());
        if (deleted > 0) {
            log.info("Purged {} expired token revocation entries", deleted);
        }
    }
}
