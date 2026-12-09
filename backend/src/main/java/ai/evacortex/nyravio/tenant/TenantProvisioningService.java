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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Manages the tenant lifecycle in multi-tenant mode.
 *
 * <p>Provisioning is sequential and all-or-nothing:
 * <ol>
 *   <li>Create tenant record (status {@code PROVISIONING})</li>
 *   <li>Validate database connectivity</li>
 *   <li>Run Flyway migrations on the tenant database</li>
 *   <li>Seed the tenant's own row in the new database</li>
 *   <li>Activate (status {@code ACTIVE})</li>
 * </ol>
 *
 * <p>Failure at any step records {@code MIGRATION_FAILED} status and does
 * not leave a half-provisioned tenant in {@code ACTIVE} state.
 */
@Service
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
public class TenantProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(TenantProvisioningService.class);

    private final TenantRepository tenantRepository;
    private final TenantDataSourceRegistry dataSourceRegistry;
    private final MultiTenantFlywayRunner flywayRunner;
    private final SecretResolutionService secretService;

    public TenantProvisioningService(TenantRepository tenantRepository,
                                     TenantDataSourceRegistry dataSourceRegistry,
                                     MultiTenantFlywayRunner flywayRunner,
                                     SecretResolutionService secretService) {
        this.tenantRepository = tenantRepository;
        this.dataSourceRegistry = dataSourceRegistry;
        this.flywayRunner = flywayRunner;
        this.secretService = secretService;
    }

    /**
     * Provisions a new tenant with its own database.
     *
     * @param tenantId    unique identifier matching {@link TenantProperties#TENANT_ID_PATTERN}
     * @param displayName human-readable tenant name
     * @param dbUrl       JDBC URL for the tenant database
     * @param dbUsername   database username (nullable if embedded in URL)
     * @param dbPasswordRef secret reference for database password (nullable)
     * @return the provisioned Tenant (status ACTIVE on success, MIGRATION_FAILED on failure)
     */
    @Transactional("controlPlaneTransactionManager")
    public Tenant provision(String tenantId, String displayName,
                            String dbUrl, String dbUsername, String dbPasswordRef) {
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(tenantId).matches()) {
            throw new IllegalArgumentException("Invalid tenant ID format: " + tenantId);
        }
        if (tenantRepository.existsById(tenantId)) {
            throw new IllegalArgumentException("Tenant already exists: " + tenantId);
        }
        if (dbUrl == null || dbUrl.isBlank()) {
            throw new IllegalArgumentException("db_url is required for multi-tenant provisioning");
        }
        if (tenantRepository.existsByDbUrlAndStatusAndIdNot(dbUrl, TenantStatus.ACTIVE, tenantId)) {
            throw new IllegalArgumentException(
                    "Database URL is already used by another active tenant. "
                            + "Each tenant requires a unique dedicated database.");
        }

        Tenant tenant = new Tenant(tenantId, displayName);
        tenant.setStatus(TenantStatus.PROVISIONING);
        tenant.setDbUrl(dbUrl);
        tenant.setDbUsername(dbUsername);
        tenant.setDbPasswordRef(dbPasswordRef);
        tenantRepository.save(tenant);
        log.info("Tenant '{}' created with status PROVISIONING", tenantId);

        try {
            flywayRunner.migrateTenant(dbUrl, dbUsername, dbPasswordRef);
            log.info("Tenant '{}' database migrated successfully", tenantId);

            seedTenantRow(tenant);

            tenant.setStatus(TenantStatus.ACTIVE);
            tenantRepository.save(tenant);
            log.info("Tenant '{}' activated", tenantId);
            return tenant;
        } catch (Exception e) {
            log.error("Provisioning failed for tenant '{}': {}", tenantId, e.getMessage(), e);
            tenant.setStatus(TenantStatus.MIGRATION_FAILED);
            tenantRepository.save(tenant);
            return tenant;
        }
    }

    /**
     * Suspends a tenant, preventing routing. The connection pool is evicted
     * after the status change commits — this ensures the control-plane
     * reflects the suspension before existing connections are dropped.
     */
    @Transactional("controlPlaneTransactionManager")
    public void suspend(String tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Tenant not found: " + tenantId));
        tenant.setStatus(TenantStatus.SUSPENDED);
        tenantRepository.save(tenant);
        evictAfterCommit(tenantId);
        log.info("Tenant '{}' suspended", tenantId);
    }

    /**
     * Deprovisions a tenant, archiving the record. The connection pool is
     * evicted after the status change commits. Does not drop the tenant
     * database — that is an operator-level action.
     */
    @Transactional("controlPlaneTransactionManager")
    public void deprovision(String tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Tenant not found: " + tenantId));
        tenant.setStatus(TenantStatus.ARCHIVED);
        tenantRepository.save(tenant);
        evictAfterCommit(tenantId);
        log.info("Tenant '{}' archived", tenantId);
    }

    /**
     * Activates a tenant after data migration by independently verifying
     * the target database state. Connects to the tenant's dedicated DB
     * and checks that Flyway migrations completed successfully and the
     * tenant's own row exists. Prevents activation of tenants with
     * incomplete or inconsistent databases.
     */
    @Transactional("controlPlaneTransactionManager")
    public void activate(String tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Tenant not found: " + tenantId));
        if (tenant.getStatus() != TenantStatus.PROVISIONING
                && tenant.getStatus() != TenantStatus.MIGRATION_FAILED) {
            throw new IllegalStateException(
                    "Cannot activate tenant '" + tenantId + "' from status "
                            + tenant.getStatus());
        }
        verifyTenantDatabase(tenant);
        tenant.setStatus(TenantStatus.ACTIVE);
        tenantRepository.save(tenant);
        log.info("Tenant '{}' activated after database verification", tenantId);
    }

    /**
     * Connects to the tenant's target database and verifies:
     * <ol>
     *   <li>At least one successful Flyway migration in
     *       {@code flyway_schema_history}</li>
     *   <li>The tenant's own row exists in the {@code tenants} table</li>
     * </ol>
     */
    private void verifyTenantDatabase(Tenant tenant) {
        String password = (tenant.getDbPasswordRef() != null
                && !tenant.getDbPasswordRef().isBlank())
                ? secretService.resolve(tenant.getDbPasswordRef()) : null;
        try (Connection conn = DriverManager.getConnection(
                tenant.getDbUrl(), tenant.getDbUsername(), password)) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM flyway_schema_history "
                            + "WHERE success = true")) {
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || rs.getLong(1) == 0) {
                        throw new IllegalStateException(
                                "Cannot activate tenant '" + tenant.getId()
                                        + "': no successful Flyway migrations "
                                        + "in target database");
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM tenants WHERE id = ?")) {
                ps.setString(1, tenant.getId());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || rs.getLong(1) == 0) {
                        throw new IllegalStateException(
                                "Cannot activate tenant '" + tenant.getId()
                                        + "': tenant row not found "
                                        + "in target database");
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot activate tenant '" + tenant.getId()
                            + "': target database unreachable ("
                            + e.getMessage() + ")", e);
        }
    }

    /**
     * Schedules pool eviction to run after the current transaction commits.
     * If the transaction rolls back, eviction is skipped — the status
     * change didn't persist, so the pool should remain valid.
     */
    private void evictAfterCommit(String tenantId) {
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        dataSourceRegistry.evict(tenantId);
                    }
                });
    }

    private static final String SEED_SQL =
            "INSERT INTO tenants (id, display_name, status, created_at, updated_at) "
                    + "VALUES (?, ?, 'ACTIVE', ?, ?) ON CONFLICT (id) DO NOTHING";

    /**
     * Seeds the tenant's own row in its database via direct JDBC so that
     * FK constraints referencing {@code tenants(id)} resolve locally.
     * Uses a separate connection to the tenant DB — not the current
     * control-plane transaction.
     */
    private void seedTenantRow(Tenant tenant) {
        String password = (tenant.getDbPasswordRef() != null && !tenant.getDbPasswordRef().isBlank())
                ? secretService.resolve(tenant.getDbPasswordRef()) : null;
        try (Connection conn = DriverManager.getConnection(
                tenant.getDbUrl(), tenant.getDbUsername(), password);
             PreparedStatement ps = conn.prepareStatement(SEED_SQL)) {
            Timestamp now = Timestamp.from(Instant.now());
            ps.setString(1, tenant.getId());
            ps.setString(2, tenant.getDisplayName());
            ps.setTimestamp(3, now);
            ps.setTimestamp(4, now);
            ps.executeUpdate();
            log.debug("Seeded tenant row in tenant database for '{}'", tenant.getId());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to seed tenant row in database for '" + tenant.getId() + "': "
                            + e.getMessage(), e);
        }
    }
}
