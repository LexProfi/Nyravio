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
 * In-memory per-IP rate limiter for authentication endpoints with
 * exponential backoff. When an IP exceeds the request threshold within
 * a window, it is blocked for an escalating duration that doubles
 * with each successive violation, up to a configured maximum.
 *
 * <p>Penalty level decays by one after each clean window (a window
 * that completes without exceeding the threshold).
 */
@Component
public class AuthRateLimiter {

    static final int DEFAULT_MAX_REQUESTS = 20;
    static final int DEFAULT_WINDOW_SECONDS = 60;
    private static final int MAX_TRACKED_IPS = 50_000;
    static final long BASE_LOCKOUT_SECONDS = 60;
    static final long MAX_LOCKOUT_SECONDS = 1800;

    private final int maxRequests;
    private final long windowMillis;
    private final ConcurrentHashMap<String, IpState> states =
            new ConcurrentHashMap<>();

    public AuthRateLimiter(IdentityProperties properties) {
        this.maxRequests = properties.authRateLimitPerMinute();
        this.windowMillis = Duration.ofSeconds(properties.authRateLimitWindowSeconds()).toMillis();
    }

    /**
     * Check whether the IP is within the allowed authentication request rate.
     *
     * @throws RateLimitException if the IP has exceeded the limit or is in lockout
     */
    public void checkRate(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return;
        }

        long now = System.currentTimeMillis();

        IpState existing = states.get(clientIp);
        if (existing != null) {
            long blocked = existing.blockedUntil.get();
            if (blocked > now) {
                long retryAfter = Math.max(1, (blocked - now) / 1000);
                throw new RateLimitException(
                        "Too many authentication requests — temporarily blocked", retryAfter);
            }

            if (!existing.isWindowExpired(now, windowMillis)) {
                int count = existing.windowCount.incrementAndGet();
                if (count > maxRequests) {
                    escalate(existing, now);
                }
                return;
            }

            // Window expired — reset and potentially decay penalty
            existing.resetWindow(now, maxRequests);
            existing.windowCount.incrementAndGet();
            return;
        }

        // Enforce IP tracking bound
        if (states.size() >= MAX_TRACKED_IPS) {
            evictExpiredEntries(now);
        }
        if (states.size() >= MAX_TRACKED_IPS) {
            throw new RateLimitException(
                    "Service under load — please retry later", windowMillis / 1000);
        }

        // Atomically create or reclaim
        IpState state = states.compute(clientIp, (ip, ex) -> {
            if (ex != null) {
                if (ex.blockedUntil.get() > now) return ex;
                if (!ex.isWindowExpired(now, windowMillis)) return ex;
                ex.resetWindow(now, maxRequests);
                return ex;
            }
            return new IpState(now);
        });

        long blocked = state.blockedUntil.get();
        if (blocked > now) {
            long retryAfter = Math.max(1, (blocked - now) / 1000);
            throw new RateLimitException(
                    "Too many authentication requests — temporarily blocked", retryAfter);
        }

        int count = state.windowCount.incrementAndGet();
        if (count > maxRequests) {
            escalate(state, now);
        }
    }

    private void escalate(IpState state, long now) {
        int level = state.penaltyLevel.getAndIncrement();
        long lockoutSeconds = Math.min(BASE_LOCKOUT_SECONDS << Math.min(level, 30), MAX_LOCKOUT_SECONDS);
        state.blockedUntil.set(now + lockoutSeconds * 1000);
        throw new RateLimitException(
                "Too many authentication requests — temporarily blocked", lockoutSeconds);
    }

    private void evictExpiredEntries(long now) {
        states.entrySet().removeIf(e -> e.getValue().isEvictable(now, windowMillis));
    }

    @Scheduled(fixedDelay = 120_000)
    void evictExpired() {
        long now = System.currentTimeMillis();
        states.entrySet().removeIf(e -> e.getValue().isEvictable(now, windowMillis));
    }

    static final class IpState {
        final AtomicLong windowStart;
        final AtomicInteger windowCount;
        final AtomicInteger penaltyLevel;
        final AtomicLong blockedUntil;

        IpState(long startTime) {
            this.windowStart = new AtomicLong(startTime);
            this.windowCount = new AtomicInteger(0);
            this.penaltyLevel = new AtomicInteger(0);
            this.blockedUntil = new AtomicLong(0);
        }

        boolean isWindowExpired(long now, long windowMillis) {
            return now - windowStart.get() > windowMillis;
        }

        void resetWindow(long now, int maxRequests) {
            int prevCount = windowCount.getAndSet(0);
            windowStart.set(now);
            // Decay penalty if previous window was clean
            if (prevCount <= maxRequests) {
                int lvl = penaltyLevel.get();
                if (lvl > 0) {
                    penaltyLevel.compareAndSet(lvl, lvl - 1);
                }
            }
        }

        boolean isEvictable(long now, long windowMillis) {
            return blockedUntil.get() <= now && isWindowExpired(now, windowMillis)
                    && penaltyLevel.get() == 0;
        }
    }
}
