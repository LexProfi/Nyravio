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
package ai.evacortex.nyravio.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(RequestObservabilityFilter.FILTER_ORDER)
public class RequestObservabilityFilter extends OncePerRequestFilter {

    static final int FILTER_ORDER = 15;
    private static final Logger log = LoggerFactory.getLogger(RequestObservabilityFilter.class);
    private static final int HASH_PREFIX_LENGTH = 16;

    private final MeterRegistry meterRegistry;
    private final MetricsConfig metricsConfig;
    private final ObservabilityProperties observabilityProperties;
    private final String requestCounter;
    private final String requestDuration;
    private final Set<String> seenTenants = ConcurrentHashMap.newKeySet();

    public RequestObservabilityFilter(MeterRegistry meterRegistry,
                                      MetricsConfig metricsConfig,
                                      ObservabilityProperties observabilityProperties) {
        this.meterRegistry = meterRegistry;
        this.metricsConfig = metricsConfig;
        this.observabilityProperties = observabilityProperties;
        this.requestCounter = observabilityProperties.metricPrefix() + ".requests.total";
        this.requestDuration = observabilityProperties.metricPrefix() + ".requests.duration";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String method = request.getMethod();
        EndpointGroup group = EndpointGroup.classify(request.getRequestURI());
        String correlationId = MDC.get("correlationId");
        String tenantId = MDC.get("tenantId");

        log.info("Request started: method={} group={} correlationId={} tenantId={}",
                method, group, correlationId, tenantId);

        metricsConfig.inFlightRequests().incrementAndGet();
        long startNanos = System.nanoTime();

        try {
            chain.doFilter(request, response);
        } finally {
            long durationNanos = System.nanoTime() - startNanos;
            long durationMs = TimeUnit.NANOSECONDS.toMillis(durationNanos);
            metricsConfig.inFlightRequests().decrementAndGet();

            int status = response.getStatus();
            String statusStr = String.valueOf(status);
            String groupName = group.name().toLowerCase(Locale.ROOT);

            Tags baseTags = Tags.of("group", groupName, "method", method, "status", statusStr);
            Tags tenantTags = resolveTenantTags(tenantId);

            Counter.builder(requestCounter)
                    .tags(baseTags)
                    .tags(tenantTags)
                    .register(meterRegistry)
                    .increment();

            Timer.builder(requestDuration)
                    .tags(baseTags)
                    .tags(tenantTags)
                    .register(meterRegistry)
                    .record(durationNanos, TimeUnit.NANOSECONDS);

            String hashedUser = hashUserId(resolveUserId());
            log.info("Request completed: method={} group={} status={} durationMs={} correlationId={} tenantId={} userId={}",
                    method, group, status, durationMs, correlationId, tenantId, hashedUser);
        }
    }

    Tags resolveTenantTags(String tenantId) {
        if (tenantId == null || tenantId.isEmpty()) {
            return Tags.empty();
        }
        if (seenTenants.contains(tenantId)) {
            return Tags.of("tenant", tenantId);
        }
        int threshold = observabilityProperties.tenantMetricCardinalityThreshold();
        if (seenTenants.size() >= threshold) {
            return Tags.empty();
        }
        seenTenants.add(tenantId);
        return Tags.of("tenant", tenantId);
    }

    private static String resolveUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getPrincipal() == null) {
            return null;
        }
        Object principal = auth.getPrincipal();
        if (principal instanceof String s && !"anonymousUser".equals(s)) {
            return s;
        }
        return null;
    }

    static String hashUserId(String userId) {
        if (userId == null || userId.isEmpty()) {
            return "anonymous";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(userId.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(hash);
            return hex.substring(0, Math.min(HASH_PREFIX_LENGTH, hex.length()));
        } catch (NoSuchAlgorithmException e) {
            return "hash-error";
        }
    }
}
