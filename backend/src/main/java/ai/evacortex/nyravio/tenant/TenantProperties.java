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
package ai.evacortex.nyravio.tenant;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.tenant")
public record TenantProperties(
        boolean singleTenant,
        String defaultId,
        PoolConfig pool) {

    public static final Pattern TENANT_ID_PATTERN =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$");

    public TenantProperties {
        if (defaultId == null || defaultId.isBlank()) {
            defaultId = "default";
        }
        if (!TENANT_ID_PATTERN.matcher(defaultId).matches()) {
            throw new IllegalArgumentException(
                    "nyravio.tenant.default-id must match pattern "
                            + TENANT_ID_PATTERN.pattern() + ": " + defaultId);
        }
        if (pool == null) {
            pool = new PoolConfig(10, 2, 30_000L, 1_800_000L, 30_000L);
        }
    }

    /**
     * Per-tenant HikariCP pool configuration used in multi-tenant mode.
     * Ignored in single-tenant mode.
     *
     * @param revalidationIntervalMs how often (ms) to re-check a cached
     *        pool's tenant status against the control-plane. Prevents
     *        serving requests for suspended/archived tenants from stale
     *        cache entries. Applies per-tenant, so the total control-plane
     *        load is bounded by {@code activeTenants / interval}. Default
     *        30 000 ms (30 s).
     */
    public record PoolConfig(
            int maximumPoolSize,
            int minimumIdle,
            long connectionTimeoutMs,
            long maxLifetimeMs,
            long revalidationIntervalMs) {

        public PoolConfig {
            if (maximumPoolSize < 1) maximumPoolSize = 10;
            if (minimumIdle < 0) minimumIdle = 2;
            if (connectionTimeoutMs < 1000) connectionTimeoutMs = 30_000L;
            if (maxLifetimeMs < 60_000) maxLifetimeMs = 1_800_000L;
            if (revalidationIntervalMs < 5_000) revalidationIntervalMs = 30_000L;
        }
    }
}
