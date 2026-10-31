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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.RateLimitException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ImageRateLimiterTest {

    @Mock
    private GeneratedImageRepository repository;

    @InjectMocks
    private ImageRateLimiter rateLimiter;

    @Test
    void tenantQuotaPassesWhenUnderLimit() {
        when(repository.countByTenantIdAndCreatedAtAfter(
                eq("t1"), any())).thenReturn(50L);

        assertThatCode(() -> rateLimiter.checkTenantQuota(
                "t1", 1, configWith(100, 20)))
                .doesNotThrowAnyException();
    }

    @Test
    void tenantQuotaThrowsWhenExceeded() {
        when(repository.countByTenantIdAndCreatedAtAfter(
                eq("t1"), any())).thenReturn(99L);

        assertThatThrownBy(() -> rateLimiter.checkTenantQuota(
                "t1", 2, configWith(100, 20)))
                .isInstanceOf(RateLimitException.class)
                .hasMessageContaining("Tenant daily");
    }

    @Test
    void tenantQuotaSkippedWhenZero() {
        assertThatCode(() -> rateLimiter.checkTenantQuota(
                "t1", 100, configWith(0, 20)))
                .doesNotThrowAnyException();
    }

    @Test
    void userRatePassesWhenUnderLimit() {
        when(repository.countByTenantIdAndUserIdAndCreatedAtAfter(
                eq("t1"), eq("u1"), any())).thenReturn(10L);

        assertThatCode(() -> rateLimiter.checkUserRate(
                "t1", "u1", 1, configWith(100, 20)))
                .doesNotThrowAnyException();
    }

    @Test
    void userRateThrowsWhenExceeded() {
        when(repository.countByTenantIdAndUserIdAndCreatedAtAfter(
                eq("t1"), eq("u1"), any())).thenReturn(19L);

        assertThatThrownBy(() -> rateLimiter.checkUserRate(
                "t1", "u1", 2, configWith(100, 20)))
                .isInstanceOf(RateLimitException.class)
                .hasMessageContaining("Per-user hourly");
    }

    @Test
    void userRateSkippedWhenZero() {
        assertThatCode(() -> rateLimiter.checkUserRate(
                "t1", "u1", 100, configWith(100, 0)))
                .doesNotThrowAnyException();
    }

    @Test
    void tenantQuotaExactBoundaryPasses() {
        when(repository.countByTenantIdAndCreatedAtAfter(
                eq("t1"), any())).thenReturn(99L);

        assertThatCode(() -> rateLimiter.checkTenantQuota(
                "t1", 1, configWith(100, 20)))
                .doesNotThrowAnyException();
    }

    private static ImageGenerationConfig configWith(
            int dailyQuota, int hourlyLimit) {
        return new ImageGenerationConfig(
                true, "openai", dailyQuota, hourlyLimit,
                true, List.of(), 4,
                List.of("1024x1024"), "1024x1024",
                "standard", "natural", 60, 30);
    }
}
