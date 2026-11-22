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

import ai.evacortex.nyravio.error.RateLimitException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-memory per-IP rate limiter for authentication endpoints
 * ({@code /api/auth/login}, {@code /api/auth/mfa/verify},
 * {@code /api/auth/register}).
 *
 * <p>Prevents brute-force login attempts and credential stuffing attacks.
 * Uses fixed-window counters that reset every {@code windowSeconds}.
 */
@Component
public class AuthRateLimiter {

    static final int DEFAULT_MAX_REQUESTS = 20;
    static final int DEFAULT_WINDOW_SECONDS = 60;
    private static final int MAX_TRACKED_IPS = 50_000;

    private final int maxRequests;
    private final long windowMillis;
    private final ConcurrentHashMap<String, WindowCounter> counters =
            new ConcurrentHashMap<>();

    public AuthRateLimiter(IdentityProperties properties) {
        this.maxRequests = properties.authRateLimitPerMinute();
        this.windowMillis = Duration.ofSeconds(properties.authRateLimitWindowSeconds()).toMillis();
    }

    /**
     * Check whether the IP is within the allowed authentication request rate.
     *
     * @throws RateLimitException if the IP has exceeded the limit
     */
    public void checkRate(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return;
        }

        long now = System.currentTimeMillis();

        // Fast path: existing non-expired counter
        WindowCounter existing = counters.get(clientIp);
        if (existing != null && !existing.isExpired(now, windowMillis)) {
            int count = existing.count.incrementAndGet();
            if (count > maxRequests) {
                long remaining = existing.windowStart.get() + windowMillis - now;
                long retryAfter = Math.max(1, remaining / 1000);
                throw new RateLimitException(
                        "Too many authentication requests", retryAfter);
            }
            return;
        }

        // Enforce IP tracking bound before creating a new counter
        if (counters.size() >= MAX_TRACKED_IPS) {
            evictExpiredEntries(now);
        }
        if (counters.size() >= MAX_TRACKED_IPS) {
            throw new RateLimitException(
                    "Service under load — please retry later", windowMillis / 1000);
        }

        // Atomically create or reset expired counter
        WindowCounter counter = counters.compute(clientIp, (ip, ex) -> {
            if (ex != null && !ex.isExpired(now, windowMillis)) return ex;
            return new WindowCounter(now);
        });
        int count = counter.count.incrementAndGet();
        if (count > maxRequests) {
            long remaining = counter.windowStart.get() + windowMillis - now;
            long retryAfter = Math.max(1, remaining / 1000);
            throw new RateLimitException(
                    "Too many authentication requests", retryAfter);
        }
    }

    private void evictExpiredEntries(long now) {
        counters.entrySet().removeIf(
                e -> e.getValue().isExpired(now, windowMillis));
    }

    @Scheduled(fixedDelay = 120_000)
    void evictExpired() {
        long now = System.currentTimeMillis();
        counters.entrySet().removeIf(
                e -> e.getValue().isExpired(now, windowMillis));
    }

    static final class WindowCounter {
        final AtomicLong windowStart;
        final AtomicInteger count;

        WindowCounter(long startTime) {
            this.windowStart = new AtomicLong(startTime);
            this.count = new AtomicInteger(0);
        }

        boolean isExpired(long now, long windowMillis) {
            return now - windowStart.get() > windowMillis;
        }
    }
}
