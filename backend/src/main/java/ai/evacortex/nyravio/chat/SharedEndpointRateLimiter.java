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

import ai.evacortex.nyravio.error.RateLimitException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-memory per-IP rate limiter for the unauthenticated {@code /api/shared/**}
 * endpoints. Uses fixed-window counters that reset every {@code windowSeconds}.
 *
 * <p>This protects against scraping and brute-force enumeration of share IDs.
 * The limiter is intentionally simple — no external dependencies — and
 * evicts stale entries periodically to bound memory.
 */
@Component
class SharedEndpointRateLimiter {

    static final int DEFAULT_MAX_REQUESTS = 60;
    static final int DEFAULT_WINDOW_SECONDS = 60;
    private static final int MAX_TRACKED_IPS = 50_000;

    private final int maxRequests;
    private final long windowMillis;
    private final ConcurrentHashMap<String, WindowCounter> counters =
            new ConcurrentHashMap<>();

    @Autowired
    SharedEndpointRateLimiter(ChatProperties properties) {
        this(properties.sharedRateLimitMaxRequests(), properties.sharedRateLimitWindowSeconds());
    }

    SharedEndpointRateLimiter() {
        this(DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW_SECONDS);
    }

    SharedEndpointRateLimiter(int maxRequests, int windowSeconds) {
        this.maxRequests = maxRequests;
        this.windowMillis = Duration.ofSeconds(windowSeconds).toMillis();
    }

    /**
     * Check whether the IP is within the allowed request rate.
     *
     * @throws RateLimitException if the IP has exceeded the limit
     */
    void checkRate(String clientIp) {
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
                    "Too many requests to shared endpoint", retryAfter);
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

    /** Evict expired windows every 2 minutes. */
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
