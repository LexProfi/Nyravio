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

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * Account lockout logic per spec §3.22: escalating lockout after repeated
 * failed login attempts. Mutates the {@link User} entity in place — the
 * caller is responsible for persisting changes within a transaction.
 */
@Service
public class AccountLockoutService {

    private final int threshold;
    private final long initialMinutes;
    private final long maxMinutes;

    public AccountLockoutService(IdentityProperties properties) {
        this.threshold = properties.lockoutThreshold();
        this.initialMinutes = properties.initialLockoutMinutes();
        this.maxMinutes = properties.maxLockoutMinutes();
    }

    /** Returns {@code true} if the account is currently locked. */
    public boolean isLocked(User user) {
        return user.isLockedAt(Instant.now());
    }

    /**
     * Records a failed login attempt. If the threshold is reached, locks the
     * account with an escalating duration and resets the attempt counter.
     *
     * @return {@code true} if this attempt triggered a new lockout
     */
    public boolean recordFailedAttempt(User user) {
        int attempts = user.getFailedLoginAttempts() + 1;
        user.setFailedLoginAttempts(attempts);

        if (attempts >= threshold) {
            Duration duration = lockoutDuration(user.getLockoutLevel());
            user.setLockedUntil(Instant.now().plus(duration));
            user.setLockoutLevel(user.getLockoutLevel() + 1);
            user.setFailedLoginAttempts(0);
            return true;
        }
        return false;
    }

    /** Clears all lockout state after a successful login. */
    public void resetOnSuccess(User user) {
        clearLockoutState(user);
    }

    /** Clears all lockout state via administrative action. */
    public void adminUnlock(User user) {
        clearLockoutState(user);
    }

    private void clearLockoutState(User user) {
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        user.setLockoutLevel(0);
    }

    private Duration lockoutDuration(int level) {
        long minutes = computeLockoutMinutes(level);
        return Duration.ofMinutes(minutes);
    }

    private long computeLockoutMinutes(int level) {
        // Escalate by doubling from initialMinutes, capped at maxMinutes
        long minutes = initialMinutes * (1L << Math.min(level, 30));
        return Math.min(minutes, maxMinutes);
    }
}
