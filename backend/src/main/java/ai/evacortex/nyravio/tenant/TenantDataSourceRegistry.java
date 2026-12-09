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
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Manages per-tenant {@link HikariDataSource} pools in multi-tenant mode.
 *
 * <p>Admission and pool management are separate concerns:
 * <ul>
 *   <li><b>Admission</b> — authoritative control-plane status check on
 *       every operation boundary. Within a Spring-managed transaction the
 *       check runs once (at first {@code resolve} call) and is stored as
 *       a transaction-scoped resource; subsequent calls in the same
 *       transaction skip the control-plane query. Outside a transaction
 *       every call is authoritative.</li>
 *   <li><b>Pool cache</b> — physical HikariCP DataSource instances, created
 *       lazily and evicted on status change or shutdown.</li>
 * </ul>
 *
 * <p>This design ensures that after a suspension commits on any application
 * instance, the next operation on any other instance is rejected immediately
 * — there is no TTL window during which stale cached status could admit a
 * request.
 *
 * <p><b>Thread safety:</b> per-tenant locks serialize pool creation and
 * eviction to prevent races where a concurrent evict closes a pool that
 * was just created by another thread.
 */
public class TenantDataSourceRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceRegistry.class);

    private static final String LOAD_SQL =
            "SELECT db_url, db_username, db_password_ref FROM tenants WHERE id = ?";

    private static final String STATUS_SQL =
            "SELECT status FROM tenants WHERE id = ?";

    private static final String URL_UNIQUENESS_SQL =
            "SELECT id FROM tenants WHERE db_url = ? AND id <> ? AND status = 'ACTIVE'";

    /**
     * Transaction-scoped resource key for admission deduplication.
     * Bound to a {@code Set<String>} of tenant IDs already admitted
     * in the current transaction; cleaned up on transaction completion.
     */
    static final Object ADMISSION_GATE_KEY = new Object();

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
     * Returns the DataSource for the given tenant. Verifies authoritative
     * admission status (deduplicated per transaction), then returns or
     * creates the physical pool.
     *
     * <p>Fails if the tenant does not exist, is not active, has no dedicated
     * database, its database URL is shared with another tenant, or its
     * database is unreachable.
     */
    public DataSource resolve(String tenantId) {
        checkAdmission(tenantId);
        return getOrCreatePool(tenantId);
    }

    /**
     * Removes and closes the pool for a tenant (e.g. on suspend or
     * deprovision). Serialized with {@link #resolve} via per-tenant lock.
     */
    public void evict(String tenantId) {
        evictPool(tenantId);
    }

    // ── Admission ────────────────────────────────────────────────────────

    /**
     * Authoritative status check against the control-plane. Within a
     * Spring-managed transaction, the result is stored as a transaction-
     * scoped resource so that subsequent calls in the same transaction
     * skip the query. Outside a transaction, every call is authoritative.
     *
     * <p>Control-plane unreachable triggers fail-closed: the request is
     * rejected and the cached pool is retained for retry.
     */
    private void checkAdmission(String tenantId) {
        // Within a transaction, skip if already admitted
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            @SuppressWarnings("unchecked")
            Set<String> admitted = (Set<String>) TransactionSynchronizationManager
                    .getResource(ADMISSION_GATE_KEY);
            if (admitted != null && admitted.contains(tenantId)) {
                return;
            }
        }

        // Authoritative check — always queries control-plane
        String status = loadTenantStatus(tenantId);
        if (!"ACTIVE".equals(status)) {
            evictPool(tenantId);
            throw new TenantResolutionException(
                    "Tenant '" + tenantId + "' is not active "
                            + "(status: " + status + ")");
        }

        // Store admission for this transaction to avoid per-query overhead
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            @SuppressWarnings("unchecked")
            Set<String> admitted = (Set<String>) TransactionSynchronizationManager
                    .getResource(ADMISSION_GATE_KEY);
            if (admitted == null) {
                admitted = new HashSet<>();
                TransactionSynchronizationManager.bindResource(
                        ADMISSION_GATE_KEY, admitted);
                Set<String> gate = admitted;
                TransactionSynchronizationManager.registerSynchronization(
                        new TransactionSynchronization() {
                            @Override
                            public void suspend() {
                                TransactionSynchronizationManager
                                        .unbindResourceIfPossible(ADMISSION_GATE_KEY);
                            }
                            @Override
                            public void resume() {
                                TransactionSynchronizationManager
                                        .unbindResourceIfPossible(ADMISSION_GATE_KEY);
                                TransactionSynchronizationManager
                                        .bindResource(ADMISSION_GATE_KEY, gate);
                            }
                            @Override
                            public void afterCompletion(int status) {
                                TransactionSynchronizationManager
                                        .unbindResourceIfPossible(ADMISSION_GATE_KEY);
                            }
                        });
            }
            admitted.add(tenantId);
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
            throw new TenantResolutionException(
                    "Cannot verify tenant '" + tenantId + "' status: "
                            + "control-plane unreachable (" + e.getMessage() + "). "
                            + "Failing closed — cached pool retained for retry.");
        }
    }

    // ── Pool management ──────────────────────────────────────────────────

    private DataSource getOrCreatePool(String tenantId) {
        CachedPool cached = pools.get(tenantId);
        if (cached != null) {
            if (cached.isClosed()) {
                pools.remove(tenantId, cached);
            } else {
                return cached.dataSource();
            }
        }

        ReentrantLock lock = tenantLocks.computeIfAbsent(
                tenantId, k -> new ReentrantLock());
        lock.lock();
        try {
            cached = pools.get(tenantId);
            if (cached != null) {
                if (cached.isClosed()) {
                    pools.remove(tenantId, cached);
                } else {
                    return cached.dataSource();
                }
            }

            DataSource created = buildPool(tenantId);
            pools.put(tenantId, new CachedPool(created));
            return created;
        } finally {
            lock.unlock();
        }
    }

    private void evictPool(String tenantId) {
        ReentrantLock lock = tenantLocks.computeIfAbsent(
                tenantId, k -> new ReentrantLock());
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

    private DataSource buildPool(String tenantId) {
        TenantDbConfig cfg = loadConfig(tenantId);
        if (cfg.dbUrl() == null || cfg.dbUrl().isBlank()) {
            throw new TenantResolutionException(
                    "Tenant '" + tenantId + "' has no dedicated database URL "
                            + "configured. Every active tenant requires a dedicated "
                            + "database in multi-tenant mode.");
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
                            "Tenant not found in control-plane registry: "
                                    + tenantId);
                }
                return new TenantDbConfig(
                        rs.getString("db_url"),
                        rs.getString("db_username"),
                        rs.getString("db_password_ref"));
            }
        } catch (SQLException e) {
            throw new TenantResolutionException(
                    "Failed to load tenant database configuration: "
                            + e.getMessage());
        }
    }

    private void validateUrlUniqueness(String tenantId, String dbUrl) {
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(URL_UNIQUENESS_SQL)) {
            ps.setString(1, dbUrl);
            ps.setString(2, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String other = rs.getString("id");
                    throw new TenantResolutionException(
                            "Database URL for tenant '" + tenantId
                                    + "' is already used by active tenant '"
                                    + other + "'. Each tenant must have a "
                                    + "unique dedicated database.");
                }
            }
        } catch (SQLException e) {
            throw new TenantResolutionException(
                    "Failed to validate database URL uniqueness: "
                            + e.getMessage());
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

    // ── Records ──────────────────────────────────────────────────────────

    private record TenantDbConfig(String dbUrl, String dbUsername,
                                  String dbPasswordRef) {}

    record CachedPool(DataSource dataSource) {
        boolean isClosed() {
            return dataSource() instanceof HikariDataSource hikari
                    && hikari.isClosed();
        }
    }
}
