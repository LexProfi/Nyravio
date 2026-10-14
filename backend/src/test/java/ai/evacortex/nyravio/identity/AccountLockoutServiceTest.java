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
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

class AccountLockoutServiceTest {

    private final AccountLockoutService service = new AccountLockoutService(
            new IdentityProperties(null, 0, 0, 4, 5, 15, 60, 0));

    private User createUser() {
        return new User("test-tenant", "test@example.com", "Test", "hash", Role.USER);
    }

    @Test
    void isLockedReturnsFalseWhenLockedUntilNull() {
        User user = createUser();
        assertThat(service.isLocked(user)).isFalse();
    }

    @Test
    void isLockedReturnsFalseWhenLockedUntilInPast() {
        User user = createUser();
        user.setLockedUntil(Instant.now().minus(1, ChronoUnit.MINUTES));
        assertThat(service.isLocked(user)).isFalse();
    }

    @Test
    void isLockedReturnsTrueWhenLockedUntilInFuture() {
        User user = createUser();
        user.setLockedUntil(Instant.now().plus(10, ChronoUnit.MINUTES));
        assertThat(service.isLocked(user)).isTrue();
    }

    @Test
    void recordFailedAttemptIncrementsCounter() {
        User user = createUser();
        service.recordFailedAttempt(user);
        assertThat(user.getFailedLoginAttempts()).isEqualTo(1);
        assertThat(user.getLockedUntil()).isNull();
    }

    @Test
    void recordFailedAttemptLocksAtThreshold() {
        User user = createUser();
        for (int i = 0; i < 4; i++) {
            assertThat(service.recordFailedAttempt(user)).isFalse();
        }
        // 5th attempt triggers lockout
        boolean locked = service.recordFailedAttempt(user);
        assertThat(locked).isTrue();
        assertThat(user.getLockedUntil()).isNotNull();
        assertThat(user.getLockedUntil()).isAfter(Instant.now());
        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockoutLevel()).isEqualTo(1);
    }

    @Test
    void lockoutEscalatesDuration() {
        User user = createUser();

        // First lockout — 15 minutes
        for (int i = 0; i < 5; i++) service.recordFailedAttempt(user);
        Instant firstLockout = user.getLockedUntil();
        assertThat(firstLockout).isBetween(
                Instant.now().plus(14, ChronoUnit.MINUTES),
                Instant.now().plus(16, ChronoUnit.MINUTES));

        // Simulate lockout expiry, then second lockout — 30 minutes
        user.setLockedUntil(Instant.now().minus(1, ChronoUnit.SECONDS));
        for (int i = 0; i < 5; i++) service.recordFailedAttempt(user);
        Instant secondLockout = user.getLockedUntil();
        assertThat(secondLockout).isBetween(
                Instant.now().plus(29, ChronoUnit.MINUTES),
                Instant.now().plus(31, ChronoUnit.MINUTES));

        // Third lockout — 60 minutes (max)
        user.setLockedUntil(Instant.now().minus(1, ChronoUnit.SECONDS));
        for (int i = 0; i < 5; i++) service.recordFailedAttempt(user);
        Instant thirdLockout = user.getLockedUntil();
        assertThat(thirdLockout).isBetween(
                Instant.now().plus(59, ChronoUnit.MINUTES),
                Instant.now().plus(61, ChronoUnit.MINUTES));
    }

    @Test
    void lockoutCapsAtMaxDuration() {
        User user = createUser();
        user.setLockoutLevel(10); // well past max

        for (int i = 0; i < 5; i++) service.recordFailedAttempt(user);
        Instant lockedUntil = user.getLockedUntil();
        // Should still be capped at 60 minutes
        assertThat(lockedUntil).isBetween(
                Instant.now().plus(59, ChronoUnit.MINUTES),
                Instant.now().plus(61, ChronoUnit.MINUTES));
    }

    @Test
    void resetOnSuccessClearsAllState() {
        User user = createUser();
        user.setFailedLoginAttempts(3);
        user.setLockedUntil(Instant.now().plus(15, ChronoUnit.MINUTES));
        user.setLockoutLevel(2);

        service.resetOnSuccess(user);

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
        assertThat(user.getLockoutLevel()).isZero();
    }

    @Test
    void adminUnlockClearsAllState() {
        User user = createUser();
        user.setFailedLoginAttempts(4);
        user.setLockedUntil(Instant.now().plus(30, ChronoUnit.MINUTES));
        user.setLockoutLevel(3);

        service.adminUnlock(user);

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
        assertThat(user.getLockoutLevel()).isZero();
    }
}
