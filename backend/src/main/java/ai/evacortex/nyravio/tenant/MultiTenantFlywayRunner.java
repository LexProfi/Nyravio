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

import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs Flyway migrations independently against each active tenant database.
 *
 * <p>Each tenant maintains its own migration history ({@code flyway_schema_history}
 * table) in its own database. A migration failure in one tenant records
 * {@link TenantStatus#MIGRATION_FAILED} but does not block other tenants.
 *
 * <p>Tenants whose {@code db_url} is null are skipped — their data is
 * collocated in the control-plane database which is migrated by the
 * standard Spring Boot Flyway auto-configuration.
 */
public class MultiTenantFlywayRunner {

    private static final Logger log = LoggerFactory.getLogger(MultiTenantFlywayRunner.class);

    private static final String ACTIVE_TENANTS_SQL =
            "SELECT id, db_url, db_username, db_password_ref FROM tenants "
                    + "WHERE status = 'ACTIVE' AND db_url IS NOT NULL";

    private static final String UPDATE_STATUS_SQL =
            "UPDATE tenants SET status = ?, updated_at = NOW() WHERE id = ?";

    private final DataSource controlPlaneDataSource;
    private final SecretResolutionService secretService;
    private final String[] migrationLocations;

    public MultiTenantFlywayRunner(DataSource controlPlaneDataSource,
                                   SecretResolutionService secretService,
                                   String[] migrationLocations) {
        this.controlPlaneDataSource = controlPlaneDataSource;
        this.secretService = secretService;
        this.migrationLocations = migrationLocations;
    }

    /**
     * Migrate all active tenants with dedicated databases.
     * Returns the list of tenant IDs that failed migration.
     */
    public List<String> migrateAll() {
        List<TenantDbRecord> tenants = loadActiveTenants();
        if (tenants.isEmpty()) {
            log.info("No tenants with dedicated databases to migrate");
            return List.of();
        }

        List<String> failures = new ArrayList<>();
        for (TenantDbRecord t : tenants) {
            try {
                migrateTenant(t);
                log.info("Tenant '{}' migrated successfully", t.id());
            } catch (Exception e) {
                log.error("Migration failed for tenant '{}': {}", t.id(), e.getMessage(), e);
                markMigrationFailed(t.id());
                failures.add(t.id());
            }
        }
        return failures;
    }

    /**
     * Migrate a single tenant database. Used during provisioning.
     */
    public void migrateTenant(String dbUrl, String dbUsername, String dbPasswordRef) {
        String password = (dbPasswordRef != null && !dbPasswordRef.isBlank())
                ? secretService.resolve(dbPasswordRef) : null;
        Flyway flyway = Flyway.configure()
                .dataSource(dbUrl, dbUsername, password)
                .locations(migrationLocations)
                .load();
        flyway.migrate();
    }

    private void migrateTenant(TenantDbRecord t) {
        migrateTenant(t.dbUrl(), t.dbUsername(), t.dbPasswordRef());
    }

    private List<TenantDbRecord> loadActiveTenants() {
        List<TenantDbRecord> result = new ArrayList<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(ACTIVE_TENANTS_SQL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.add(new TenantDbRecord(
                        rs.getString("id"),
                        rs.getString("db_url"),
                        rs.getString("db_username"),
                        rs.getString("db_password_ref")));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to load tenant list for migration: " + e.getMessage(), e);
        }
        return result;
    }

    private void markMigrationFailed(String tenantId) {
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(UPDATE_STATUS_SQL)) {
            ps.setString(1, TenantStatus.MIGRATION_FAILED.name());
            ps.setString(2, tenantId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Failed to mark tenant '{}' as MIGRATION_FAILED: {}",
                    tenantId, e.getMessage());
        }
    }

    private record TenantDbRecord(String id, String dbUrl,
                                  String dbUsername, String dbPasswordRef) {}
}
