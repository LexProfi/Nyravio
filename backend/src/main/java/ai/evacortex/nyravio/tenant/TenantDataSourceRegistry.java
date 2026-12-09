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

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages per-tenant {@link HikariDataSource} pools in multi-tenant mode.
 *
 * <p>Every active tenant must have a dedicated database ({@code db_url} column).
 * There is no colocation fallback — a tenant without a configured database URL
 * cannot be resolved and is rejected at routing time.
 *
 * <p>Tenant connection metadata is read from the control-plane database via
 * plain JDBC to avoid a circular dependency on the routing DataSource.
 * DataSource instances are created lazily on first access and cached.
 *
 * <p><b>Thread safety:</b> per-tenant locks serialize pool creation and eviction
 * to prevent races where a concurrent evict closes a pool that was just created
 * by another thread.
 *
 * <p><b>Status revalidation:</b> cached pools are periodically revalidated
 * against the control-plane to detect status changes (suspension, archival)
 * made by other application instances. The interval is configurable via
 * {@link TenantProperties.PoolConfig#revalidationIntervalMs} (default 30 s).
 * This bounds control-plane load to at most
 * {@code activeTenants / revalidationInterval} queries, not one per SQL call.
 */
public class TenantDataSourceRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceRegistry.class);

    private static final String LOAD_SQL =
            "SELECT db_url, db_username, db_password_ref, status "
                    + "FROM tenants WHERE id = ?";

    private static final String STATUS_SQL =
            "SELECT status FROM tenants WHERE id = ?";

    private static final String URL_UNIQUENESS_SQL =
            "SELECT id FROM tenants WHERE db_url = ? AND id <> ? AND status = 'ACTIVE'";

    private final ConcurrentHashMap<String, CachedPool> pools = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> tenantLocks = new ConcurrentHashMap<>();
    private final DataSource controlPlaneDataSource;
    private final TenantProperties properties;
    private final SecretResolutionService secretService;

    public TenantDataSourceRegistry(DataSource controlPlaneDataSource,
                                    TenantProperties properties,
                                    SecretResolutionService secretService) {
        this.controlPlaneDataSource = controlPlaneDataSource;
        this.properties = properties;
        this.secretService = secretService;
    }

    /**
     * Returns the DataSource for the given tenant. Fails if the tenant does
     * not exist, is not active, has no dedicated database, its database URL
     * is shared with another tenant, or its database is unreachable.
     *
     * <p>On cache hit the pool is returned immediately unless it is closed
     * or the revalidation TTL has expired. An expired TTL triggers a
     * lightweight status check against the control-plane; a non-ACTIVE
     * result evicts the pool and fails the request.
     */
    public DataSource resolve(String tenantId) {
        CachedPool cached = pools.get(tenantId);
        if (cached != null) {
            if (cached.isClosed()) {
                pools.remove(tenantId, cached);
            } else if (needsRevalidation(cached)) {
                revalidateOrEvict(tenantId, cached);
                cached = pools.get(tenantId);
                if (cached != null) {
                    return cached.dataSource();
                }
                // Evicted — fall through to rebuild
            } else {
                return cached.dataSource();
            }
        }

        ReentrantLock lock = tenantLocks.computeIfAbsent(tenantId, k -> new ReentrantLock());
        lock.lock();
        try {
            // Double-check under lock — another thread may have created it
            cached = pools.get(tenantId);
            if (cached != null) {
                if (cached.isClosed()) {
                    pools.remove(tenantId, cached);
                } else {
                    return cached.dataSource();
                }
            }

            DataSource created = buildPool(tenantId);
            pools.put(tenantId, new CachedPool(created, Instant.now()));
            return created;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Removes and closes the pool for a tenant (e.g. on suspend or deprovision).
     * Serialized with {@link #resolve} via per-tenant lock to prevent a
     * concurrent resolve from inserting a new pool after eviction.
     */
    public void evict(String tenantId) {
        ReentrantLock lock = tenantLocks.computeIfAbsent(tenantId, k -> new ReentrantLock());
        lock.lock();
        try {
            CachedPool removed = pools.remove(tenantId);
            if (removed != null) {
                closeQuietly(removed.dataSource());
            }
        } finally {
            lock.unlock();
            tenantLocks.remove(tenantId);
        }
    }

    private boolean needsRevalidation(CachedPool cached) {
        long ageMs = Duration.between(cached.validatedAt(), Instant.now()).toMillis();
        return ageMs > properties.pool().revalidationIntervalMs();
    }

    /**
     * Checks the tenant's authoritative status in the control-plane. If still
     * ACTIVE, refreshes the validation timestamp. Otherwise evicts the pool
     * and throws so the caller gets a clear error.
     */
    private void revalidateOrEvict(String tenantId, CachedPool cached) {
        String status = loadTenantStatus(tenantId);
        if ("ACTIVE".equals(status)) {
            pools.replace(tenantId, cached,
                    new CachedPool(cached.dataSource(), Instant.now()));
        } else {
            log.info("Evicting pool for tenant '{}' — status changed to '{}'",
                    tenantId, status);
            evict(tenantId);
            throw new TenantResolutionException(
                    "Tenant '" + tenantId + "' is not active (status: " + status + ")");
        }
    }

    private String loadTenantStatus(String tenantId) {
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(STATUS_SQL)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return rs.getString("status");
            }
        } catch (SQLException e) {
            log.warn("Status revalidation failed for tenant '{}': {}",
                    tenantId, e.getMessage());
            // On transient control-plane errors, skip eviction and let the
            // cached pool continue serving. The next revalidation will retry.
            return "ACTIVE";
        }
    }

    private DataSource buildPool(String tenantId) {
        TenantDbConfig cfg = loadConfig(tenantId);
        if (cfg.dbUrl() == null || cfg.dbUrl().isBlank()) {
            throw new TenantResolutionException(
                    "Tenant '" + tenantId + "' has no dedicated database URL configured. "
                            + "Every active tenant requires a dedicated database in multi-tenant mode.");
        }
        validateUrlUniqueness(tenantId, cfg.dbUrl());
        return buildHikariDataSource(tenantId, cfg);
    }

    private TenantDbConfig loadConfig(String tenantId) {
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(LOAD_SQL)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new TenantResolutionException(
                            "Tenant not found in control-plane registry: " + tenantId);
                }
                String status = rs.getString("status");
                if (!"ACTIVE".equals(status)) {
                    throw new TenantResolutionException(
                            "Tenant '" + tenantId + "' is not active (status: " + status + ")");
                }
                return new TenantDbConfig(
                        rs.getString("db_url"),
                        rs.getString("db_username"),
                        rs.getString("db_password_ref"));
            }
        } catch (SQLException e) {
            throw new TenantResolutionException(
                    "Failed to load tenant database configuration: " + e.getMessage());
        }
    }

    /**
     * Verifies that no other active tenant uses the same database URL.
     * Database-per-tenant isolation requires a one-to-one mapping between
     * tenants and databases.
     */
    private void validateUrlUniqueness(String tenantId, String dbUrl) {
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(URL_UNIQUENESS_SQL)) {
            ps.setString(1, dbUrl);
            ps.setString(2, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String other = rs.getString("id");
                    throw new TenantResolutionException(
                            "Database URL for tenant '" + tenantId + "' is already used by "
                                    + "active tenant '" + other + "'. "
                                    + "Each tenant must have a unique dedicated database.");
                }
            }
        } catch (SQLException e) {
            throw new TenantResolutionException(
                    "Failed to validate database URL uniqueness: " + e.getMessage());
        }
    }

    private DataSource buildHikariDataSource(String tenantId, TenantDbConfig cfg) {
        HikariConfig hc = new HikariConfig();
        hc.setPoolName("HikariPool-tenant-" + tenantId);
        hc.setJdbcUrl(cfg.dbUrl());
        if (cfg.dbUsername() != null && !cfg.dbUsername().isBlank()) {
            hc.setUsername(cfg.dbUsername());
        }
        if (cfg.dbPasswordRef() != null && !cfg.dbPasswordRef().isBlank()) {
            hc.setPassword(secretService.resolve(cfg.dbPasswordRef()));
        }

        TenantProperties.PoolConfig pool = properties.pool();
        hc.setMaximumPoolSize(pool.maximumPoolSize());
        hc.setMinimumIdle(pool.minimumIdle());
        hc.setConnectionTimeout(pool.connectionTimeoutMs());
        hc.setMaxLifetime(pool.maxLifetimeMs());

        log.info("Creating dedicated connection pool for tenant '{}' → {}",
                tenantId, cfg.dbUrl());
        return new HikariDataSource(hc);
    }

    @PreDestroy
    void shutdown() {
        log.info("Shutting down {} tenant connection pool(s)", pools.size());
        pools.values().forEach(cp -> closeQuietly(cp.dataSource()));
        pools.clear();
        tenantLocks.clear();
    }

    private void closeQuietly(DataSource ds) {
        if (ds instanceof HikariDataSource hikari) {
            try {
                hikari.close();
            } catch (Exception e) {
                log.warn("Error closing tenant pool '{}': {}",
                        hikari.getPoolName(), e.getMessage());
            }
        }
    }

    private record TenantDbConfig(String dbUrl, String dbUsername, String dbPasswordRef) {}

    record CachedPool(DataSource dataSource, Instant validatedAt) {
        boolean isClosed() {
            return dataSource() instanceof HikariDataSource hikari && hikari.isClosed();
        }
    }
}
