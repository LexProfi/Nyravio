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

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class TokenRevocationCacheServiceTest {

    @Autowired
    private TokenRevocationCacheService cacheService;

    @Autowired
    private TokenRevocationRepository revocationRepository;

    @BeforeEach
    void setUp() {
        cacheService.invalidate();
    }

    @AfterEach
    void tearDown() {
        revocationRepository.deleteAll();
        cacheService.invalidate();
    }

    @Test
    void returnsTrueForRevokedJti() {
        revocationRepository.save(new TokenRevocation(
                "revoked-jti-1", "user1", "test-tenant",
                Instant.now().plusSeconds(3600)));

        cacheService.invalidate();
        assertThat(cacheService.isRevoked("revoked-jti-1")).isTrue();
    }

    @Test
    void returnsFalseForUnknownJti() {
        assertThat(cacheService.isRevoked("unknown-jti")).isFalse();
    }

    @Test
    void refreshesAfterInvalidation() {
        // Initially not revoked
        assertThat(cacheService.isRevoked("new-jti")).isFalse();

        // Add revocation entry
        revocationRepository.save(new TokenRevocation(
                "new-jti", "user1", "test-tenant",
                Instant.now().plusSeconds(3600)));

        // Still cached as not-revoked (within TTL)
        // After invalidation, should see the new entry
        cacheService.invalidate();
        assertThat(cacheService.isRevoked("new-jti")).isTrue();
    }
}
