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
import java.util.concurrent.ConcurrentHashMap;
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
 * DataSource instances are created lazily on first access and cached for the
 * application lifetime.
 */
public class TenantDataSourceRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantDataSourceRegistry.class);

    private static final String LOAD_SQL =
            "SELECT db_url, db_username, db_password_ref, status "
                    + "FROM tenants WHERE id = ?";

    private final ConcurrentHashMap<String, DataSource> pools = new ConcurrentHashMap<>();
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
     * not exist, is not active, has no dedicated database, or its database
     * is unreachable.
     */
    public DataSource resolve(String tenantId) {
        DataSource cached = pools.get(tenantId);
        if (cached != null) {
            return cached;
        }
        // Avoid computeIfAbsent — the mapping function performs I/O (JDBC +
        // HikariCP pool creation) which can block the CHM segment and cause
        // deadlocks under contention.
        DataSource created = buildPool(tenantId);
        DataSource existing = pools.putIfAbsent(tenantId, created);
        if (existing != null) {
            closeQuietly(created);
            return existing;
        }
        return created;
    }

    /**
     * Removes and closes the pool for a tenant (e.g. on suspend or deprovision).
     */
    public void evict(String tenantId) {
        DataSource removed = pools.remove(tenantId);
        closeQuietly(removed);
    }

    private DataSource buildPool(String tenantId) {
        TenantDbConfig cfg = loadConfig(tenantId);
        if (cfg.dbUrl() == null || cfg.dbUrl().isBlank()) {
            throw new TenantResolutionException(
                    "Tenant '" + tenantId + "' has no dedicated database URL configured. "
                            + "Every active tenant requires a dedicated database in multi-tenant mode.");
        }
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
        pools.values().forEach(this::closeQuietly);
        pools.clear();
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
}
