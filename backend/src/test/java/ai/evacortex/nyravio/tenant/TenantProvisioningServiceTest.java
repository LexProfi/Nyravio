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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Verifies provisioning service lifecycle invariants:
 * <ul>
 *   <li>Pool eviction runs after commit, not before</li>
 *   <li>Activation requires verified data migration, not just schema presence</li>
 *   <li>Activation only allowed from PROVISIONING / MIGRATION_FAILED status</li>
 * </ul>
 */
class TenantProvisioningServiceTest {

    private TenantRepository tenantRepository;
    private TenantDataSourceRegistry dataSourceRegistry;
    private TenantDataMigrationService migrationService;
    private TenantProvisioningService service;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(TenantRepository.class);
        dataSourceRegistry = mock(TenantDataSourceRegistry.class);
        MultiTenantFlywayRunner flywayRunner = mock(MultiTenantFlywayRunner.class);
        SecretResolutionService secretService = mock(SecretResolutionService.class);
        migrationService = mock(TenantDataMigrationService.class);
        service = new TenantProvisioningService(
                tenantRepository, dataSourceRegistry, flywayRunner,
                secretService, migrationService);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    // ── Eviction after commit ────────────────────────────────────────────

    @Test
    void suspendEvictsPoolAfterCommitNotBefore() {
        Tenant tenant = new Tenant("test", "Test Tenant");
        tenant.setStatus(TenantStatus.ACTIVE);
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));
        when(tenantRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        service.suspend("test");

        // Before commit — evict must NOT have been called
        verify(dataSourceRegistry, never()).evict("test");
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.SUSPENDED);

        // Simulate commit
        for (TransactionSynchronization sync :
                TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        // After commit — evict must have been called
        verify(dataSourceRegistry).evict("test");
    }

    @Test
    void deprovisionEvictsPoolAfterCommitNotBefore() {
        Tenant tenant = new Tenant("test", "Test Tenant");
        tenant.setStatus(TenantStatus.ACTIVE);
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));
        when(tenantRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        service.deprovision("test");

        verify(dataSourceRegistry, never()).evict("test");
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ARCHIVED);

        for (TransactionSynchronization sync :
                TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        verify(dataSourceRegistry).evict("test");
    }

    // ── Activation with migration verification ───────────────────────────

    @Test
    void activateSucceedsWhenMigrationVerified() {
        Tenant tenant = tenantWithDb("test", TenantStatus.PROVISIONING,
                "jdbc:test:db", "user", "ref");
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));
        when(tenantRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(migrationService.verifyMigration(
                eq("test"), eq("jdbc:test:db"), eq("user"), eq("ref")))
                .thenReturn(true);

        service.activate("test");

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        verify(tenantRepository).save(tenant);
    }

    @Test
    void activateSucceedsFromMigrationFailedStatus() {
        Tenant tenant = tenantWithDb("test", TenantStatus.MIGRATION_FAILED,
                "jdbc:test:db", "user", null);
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));
        when(tenantRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(migrationService.verifyMigration(
                eq("test"), eq("jdbc:test:db"), eq("user"), isNull()))
                .thenReturn(true);

        service.activate("test");

        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
    }

    @Test
    void activateRejectsUnmigratedDatabase() {
        Tenant tenant = tenantWithDb("test", TenantStatus.PROVISIONING,
                "jdbc:test:db", "user", "ref");
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));
        when(migrationService.verifyMigration(
                eq("test"), eq("jdbc:test:db"), eq("user"), eq("ref")))
                .thenReturn(false);

        assertThatThrownBy(() -> service.activate("test"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("data migration not verified");

        // Status must NOT have changed
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.PROVISIONING);
        verify(tenantRepository, never()).save(any());
    }

    @Test
    void activateRejectsFromActiveStatus() {
        Tenant tenant = new Tenant("test", "Test Tenant");
        // Constructor sets ACTIVE by default
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));

        assertThatThrownBy(() -> service.activate("test"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot activate")
                .hasMessageContaining("ACTIVE");
    }

    @Test
    void activateRejectsFromSuspendedStatus() {
        Tenant tenant = new Tenant("test", "Test Tenant");
        tenant.setStatus(TenantStatus.SUSPENDED);
        when(tenantRepository.findById("test")).thenReturn(Optional.of(tenant));

        assertThatThrownBy(() -> service.activate("test"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot activate")
                .hasMessageContaining("SUSPENDED");
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private static Tenant tenantWithDb(String id, TenantStatus status,
                                        String dbUrl, String dbUsername,
                                        String dbPasswordRef) {
        Tenant tenant = new Tenant(id, "Test Tenant");
        tenant.setStatus(status);
        tenant.setDbUrl(dbUrl);
        tenant.setDbUsername(dbUsername);
        tenant.setDbPasswordRef(dbPasswordRef);
        return tenant;
    }
}
