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

        if (counters.size() > MAX_TRACKED_IPS) {
            evictStale(now);
        }

        WindowCounter counter = counters.compute(clientIp, (ip, existing) -> {
            if (existing == null || existing.isExpired(now, windowMillis)) {
                return new WindowCounter(now);
            }
            return existing;
        });

        int count = counter.count.incrementAndGet();
        if (count > maxRequests) {
            long remaining = counter.windowStart.get() + windowMillis - now;
            long retryAfter = Math.max(1, remaining / 1000);
            throw new RateLimitException(
                    "Too many authentication requests", retryAfter);
        }
    }

    private void evictStale(long now) {
        counters.entrySet().removeIf(
                e -> e.getValue().isExpired(now, windowMillis));
        if (counters.size() > MAX_TRACKED_IPS) {
            // Hard cap: evict oldest windows regardless of count
            counters.entrySet().stream()
                    .sorted((a, b) -> Long.compare(
                            a.getValue().windowStart.get(),
                            b.getValue().windowStart.get()))
                    .limit(counters.size() - MAX_TRACKED_IPS)
                    .map(java.util.Map.Entry::getKey)
                    .toList()
                    .forEach(counters::remove);
        }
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
