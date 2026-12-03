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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.identity")
public record IdentityProperties(
        String signingSecret,
        long accessTokenSeconds,
        long refreshTokenSeconds,
        int bcryptStrength,
        int lockoutThreshold,
        long initialLockoutMinutes,
        long maxLockoutMinutes,
        long pendingMfaTokenSeconds,
        int trustedDeviceTtlDays,
        int passwordHistorySize,
        int passwordResetRateLimitPerHour,
        int maxSessionsPerUser,
        int authRateLimitPerMinute,
        int minPasswordLength,
        int maxPasswordLength,
        int revocationCacheTtlSeconds,
        int defaultMultiTenantMaxSessions,
        int authRateLimitWindowSeconds,
        int securityEpochCacheTtlSeconds,
        int sessionExistenceCacheTtlSeconds,
        Boolean secureCookies
) {
    public IdentityProperties {
        if (accessTokenSeconds <= 0) accessTokenSeconds = 900;
        if (refreshTokenSeconds <= 0) refreshTokenSeconds = 604_800;
        if (bcryptStrength <= 0) bcryptStrength = 12;
        if (bcryptStrength < 4 || bcryptStrength > 31) {
            throw new IllegalArgumentException(
                    "nyravio.identity.bcrypt-strength must be between 4 and 31 (got " + bcryptStrength + ")");
        }
        if (lockoutThreshold <= 0) lockoutThreshold = 5;
        if (initialLockoutMinutes <= 0) initialLockoutMinutes = 15;
        if (maxLockoutMinutes <= 0) maxLockoutMinutes = 60;
        if (pendingMfaTokenSeconds <= 0) pendingMfaTokenSeconds = 300;
        if (trustedDeviceTtlDays <= 0) trustedDeviceTtlDays = 30;
        if (passwordHistorySize <= 0) passwordHistorySize = 5;
        if (passwordResetRateLimitPerHour <= 0) passwordResetRateLimitPerHour = 3;
        if (authRateLimitPerMinute <= 0) authRateLimitPerMinute = 20;
        if (minPasswordLength <= 0) minPasswordLength = 8;
        if (maxPasswordLength <= 0) maxPasswordLength = 1024;
        if (minPasswordLength < 6) {
            throw new IllegalArgumentException(
                    "nyravio.identity.min-password-length must be >= 6 (got " + minPasswordLength + ")");
        }
        if (maxPasswordLength < minPasswordLength) {
            throw new IllegalArgumentException(
                    "nyravio.identity.max-password-length (" + maxPasswordLength
                            + ") must be >= min-password-length (" + minPasswordLength + ")");
        }
        if (revocationCacheTtlSeconds <= 0) revocationCacheTtlSeconds = 30;
        if (defaultMultiTenantMaxSessions <= 0) defaultMultiTenantMaxSessions = 10;
        if (authRateLimitWindowSeconds <= 0) authRateLimitWindowSeconds = 60;
        if (securityEpochCacheTtlSeconds <= 0) securityEpochCacheTtlSeconds = 5;
        if (sessionExistenceCacheTtlSeconds <= 0) sessionExistenceCacheTtlSeconds = 10;
        if (secureCookies == null) secureCookies = Boolean.TRUE;
    }
}
