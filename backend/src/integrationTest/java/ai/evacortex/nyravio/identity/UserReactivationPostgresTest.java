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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.account.UserAdminService;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.permission.GrantType;
import ai.evacortex.nyravio.permission.GranteeType;
import ai.evacortex.nyravio.permission.Permission;
import ai.evacortex.nyravio.permission.PermissionGrant;
import ai.evacortex.nyravio.permission.PermissionGrantRepository;
import ai.evacortex.nyravio.permission.PermissionService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class UserReactivationPostgresTest extends PostgresIntegrationTestBase {
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired SessionService sessions;
    @Autowired SessionRepository sessionRows;
    @Autowired UserAdminService admin;
    @Autowired SecurityEpochCacheService epochs;
    @Autowired PermissionService permissions;
    @Autowired PermissionGrantRepository grants;
    @Autowired TransactionTemplate transactions;

    private final String tenant = UUID.randomUUID().toString();
    private final String session = UUID.randomUUID().toString();
    private String id;

    @BeforeEach
    void disabledAccount() {
        TenantContext.set(tenant);
        tenants.save(new Tenant(tenant, "Reactivation"));
        var user = new User(tenant, "disabled@example.test", "Disabled", "unused", Role.USER);
        user.setEnabled(false);
        id = users.save(user).getId();
        sessions.createSession(session, id, tenant, UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), "browser", "192.0.2.1", Instant.now().plusSeconds(600));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void everyCommittedTransitionAdvancesThePersistedEpoch() {
        assertThatThrownBy(() -> admin.enableUser("foreign", id, "admin"))
                .isInstanceOf(EntityNotFoundException.class);
        assertState(false, 0);
        admin.enableUser(tenant, id, "admin");
        assertState(true, 1);
        assertThat(sessionRows.existsById(session)).isFalse();
        admin.disableUser(tenant, id, "admin");
        assertState(false, 2);
        admin.enableUser(tenant, id, "admin");
        assertState(true, 3);
    }

    @Test
    void rollbackPreservesSessionAndBothCachesUntilACommittedReactivation() {
        assertThat(epochs.isEpochCurrent(id, 0)).isTrue();
        long generation = epochs.evictionGeneration();
        assertThat(permissions.getEffective(tenant, id)).doesNotContain(Permission.WRITE_MODELS);
        // A direct grant makes eviction observable without invalidating the cached permissions.
        grants.save(new PermissionGrant(tenant, GranteeType.USER, id, Permission.WRITE_MODELS, GrantType.GRANT));
        transactions.executeWithoutResult(status -> {
            admin.enableUser(tenant, id, "admin");
            users.flush();
            assertThat(sessionRows.existsById(session)).isFalse();
            status.setRollbackOnly();
        });
        assertState(false, 0);
        assertThat(sessionRows.existsById(session)).isTrue();
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        assertThat(permissions.getEffective(tenant, id)).doesNotContain(Permission.WRITE_MODELS);

        transactions.executeWithoutResult(status -> {
            admin.enableUser(tenant, id, "admin");
            assertThat(epochs.evictionGeneration()).isEqualTo(generation);
            assertThat(permissions.getEffective(tenant, id)).doesNotContain(Permission.WRITE_MODELS);
        });
        assertThat(permissions.getEffective(tenant, id)).contains(Permission.WRITE_MODELS);
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(epochs.isEpochCurrent(id, 0)).isFalse();
        assertThat(epochs.isEpochCurrent(id, 1)).isTrue();
    }

    @Test
    void laterManagedUserEditsCannotRestoreAnOlderEpoch() {
        transactions.executeWithoutResult(status -> {
            var user = users.findById(id).orElseThrow();
            users.incrementSecurityEpoch(id);
            users.incrementSecurityEpoch(id);
            user.setDisplayName("Changed");
        });
        assertState(false, 2);
        assertThat(users.findById(id).orElseThrow().getDisplayName()).isEqualTo("Changed");
    }

    private void assertState(boolean enabled, long epoch) {
        var stored = users.findById(id).orElseThrow();
        assertThat(stored.isEnabled()).isEqualTo(enabled);
        assertThat(stored.getSecurityEpoch()).isEqualTo(epoch);
    }
}
