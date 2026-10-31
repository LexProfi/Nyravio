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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.error.RateLimitException;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
public class ImageRateLimiter {

    private static final Duration DAILY_WINDOW = Duration.ofHours(24);
    private static final Duration HOURLY_WINDOW = Duration.ofHours(1);

    private final GeneratedImageRepository repository;

    public ImageRateLimiter(GeneratedImageRepository repository) {
        this.repository = repository;
    }

    public void checkTenantQuota(String tenantId, int requestedCount,
                                  ImageGenerationConfig config) {
        int quota = config.dailyQuotaPerTenant();
        if (quota <= 0) {
            return;
        }

        Instant windowStart = Instant.now().minus(DAILY_WINDOW);
        long used = repository.countByTenantIdAndCreatedAtAfter(
                tenantId, windowStart);

        if (used + requestedCount > quota) {
            long secondsUntilReset = DAILY_WINDOW.toSeconds();
            throw new RateLimitException(
                    "Tenant daily image generation quota exceeded ("
                            + quota + " images per 24 hours)",
                    secondsUntilReset);
        }
    }

    public void checkUserRate(String tenantId, String userId,
                               int requestedCount,
                               ImageGenerationConfig config) {
        int limit = config.hourlyLimitPerUser();
        if (limit <= 0) {
            return;
        }

        Instant windowStart = Instant.now().minus(HOURLY_WINDOW);
        long used = repository.countByTenantIdAndUserIdAndCreatedAtAfter(
                tenantId, userId, windowStart);

        if (used + requestedCount > limit) {
            long secondsUntilReset = HOURLY_WINDOW.toSeconds();
            throw new RateLimitException(
                    "Per-user hourly image generation limit exceeded ("
                            + limit + " images per hour)",
                    secondsUntilReset);
        }
    }
}
