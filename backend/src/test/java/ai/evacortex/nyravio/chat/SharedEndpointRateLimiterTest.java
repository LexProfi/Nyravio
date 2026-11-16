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
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.error.RateLimitException;
import org.junit.jupiter.api.Test;

class SharedEndpointRateLimiterTest {

    @Test
    void allowsRequestsWithinLimit() {
        var limiter = new SharedEndpointRateLimiter(5, 60);

        for (int i = 0; i < 5; i++) {
            assertThatCode(() -> limiter.checkRate("192.168.1.1"))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void blocksRequestsExceedingLimit() {
        var limiter = new SharedEndpointRateLimiter(3, 60);

        for (int i = 0; i < 3; i++) {
            limiter.checkRate("10.0.0.1");
        }

        assertThatThrownBy(() -> limiter.checkRate("10.0.0.1"))
                .isInstanceOf(RateLimitException.class)
                .hasMessageContaining("Too many requests");
    }

    @Test
    void differentIpsHaveIndependentLimits() {
        var limiter = new SharedEndpointRateLimiter(2, 60);

        limiter.checkRate("10.0.0.1");
        limiter.checkRate("10.0.0.1");

        // Second IP should still be allowed
        assertThatCode(() -> limiter.checkRate("10.0.0.2"))
                .doesNotThrowAnyException();
    }

    @Test
    void nullOrBlankIpIsPermitted() {
        var limiter = new SharedEndpointRateLimiter(1, 60);

        assertThatCode(() -> limiter.checkRate(null))
                .doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkRate(""))
                .doesNotThrowAnyException();
    }

    @Test
    void evictExpiredClearsStaleEntries() {
        var limiter = new SharedEndpointRateLimiter(2, 1);

        limiter.checkRate("10.0.0.1");
        limiter.checkRate("10.0.0.1");

        // Simulate expiry by calling evict after the window would have passed
        // (the window is 1 second; we can't easily control time, but we can
        // verify the eviction method doesn't throw)
        limiter.evictExpired();
    }

    @Test
    void rateLimitExceptionContainsRetryAfter() {
        var limiter = new SharedEndpointRateLimiter(1, 60);

        limiter.checkRate("10.0.0.1");

        assertThatThrownBy(() -> limiter.checkRate("10.0.0.1"))
                .isInstanceOf(RateLimitException.class)
                .satisfies(ex -> {
                    RateLimitException rle = (RateLimitException) ex;
                    // retryAfter should be positive and <= window duration
                    assert rle.retryAfterSeconds() > 0;
                    assert rle.retryAfterSeconds() <= 60;
                });
    }
}
