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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.account.CreateLocalUser;
import ai.evacortex.nyravio.account.UserAdminService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JitProvisioningPostgresTest extends FederationPostgresSupport {
    @Autowired TransactionTemplate transactions;
    @Autowired UserAdminService accounts;
    @Autowired JitProvisioningService jit;

    private CreateLocalUser local(String email) {
        return new CreateLocalUser(email, "Local", UUID.randomUUID() + "Z9!", null);
    }

    @Test
    void onlyOneConcurrentCreatorCanClaimTheNormalizedEmail() throws Exception {
        String actor = existingUser(tenant).getId();
        var barrier = new CyclicBarrier(2);
        var first = local("New@example.test");
        var second = local("new@example.test");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = List.of(first, second).stream().map(request -> pool.submit(() -> {
                TenantContext.set(tenant);
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    var result = accounts.create(tenant, actor, request);
                    assertThat(result.role()).isEqualTo(Role.USER);
                    assertThat(result.toString().contains(request.password())).isFalse();
                    return true;
                } catch (ConflictException conflict) {
                    assertThat(conflict.getMessage().contains(request.password())).isFalse();
                    return false;
                } finally {
                    TenantContext.clear();
                }
            })).toList();
            assertThat(List.of(results.get(0).get(15, TimeUnit.SECONDS), results.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        var user = users.findByTenantIdAndEmail(tenant, second.email()).orElseThrow();
        var rows = jdbc.queryForList("select * from audit_log where tenant_id = ? and resource_id = ?",
                tenant, user.getId());
        assertThat(rows.size()).isOne();
        String audit = rows.toString();
        assertThat(audit.contains(first.password()) || audit.contains(second.password())
                || audit.contains(user.getPasswordHash())).isFalse();
        assertThat(users.findByTenantIdAndEmail(otherTenant, second.email())).isEmpty();
    }

    @Test
    void federatedIdentityCannotBeConvertedToLocalByCollision() {
        String actor = existingUser(tenant).getId();
        var provider = new FederationProvider(tenant, "Directory", FederationProtocol.OIDC);
        provider.setDefaultRole("USER");
        provider.setJitProvisioning(true);
        var external = jit.provisionOrMatch("member@example.test", "External", tenant, provider);
        String original = external.getPasswordHash();
        assertThatThrownBy(() -> accounts.create(tenant, actor, local("MEMBER@example.test")))
                .isInstanceOf(ConflictException.class);
        var stored = users.findByTenantIdAndEmail(tenant, external.getEmail()).orElseThrow();
        assertThat(stored.getId()).isEqualTo(external.getId());
        assertThat(stored.getDisplayName()).isEqualTo("External");
        assertThat(stored.getRole()).isEqualTo(Role.USER);
        assertThat(stored.getPasswordHash().equals(original)).isTrue();
        assertThat(jit.provisionOrMatch(external.getEmail(), "External", tenant, provider).getId())
                .isEqualTo(stored.getId());
    }

    @Test
    void mandatoryFederationAndTenantBoundariesApplyBeforeCreation() {
        String actor = existingUser(tenant).getId();
        var request = local("new@example.test");
        assertThatThrownBy(() -> accounts.create(tenant, actor,
                new CreateLocalUser(request.email(), "Name", request.password(), Role.ADMIN)))
                .isInstanceOf(ForbiddenOperationException.class);
        jdbc.update("insert into admin_config (tenant_id, config_key, config_value) values (?, ?, 'true')",
                tenant, "identity.federation.sso-only");
        assertThatThrownBy(() -> accounts.create(tenant, actor, request))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThat(users.countByTenantId(tenant)).isOne();
    }

    @Test
    void emailConflictPreservesDisabledAccountAndCredentials() {
        var local = existingUser(tenant);
        local.setEnabled(false);
        users.save(local);
        var candidate = new User(tenant, EMAIL, "External", "different-hash", Role.USER);
        transactions.executeWithoutResult(status -> {
            assertThat(users.insertProvisionedUser(candidate)).isZero();
            var stored = users.findByTenantIdAndEmail(tenant, EMAIL).orElseThrow();
            assertThat(stored.getId()).isEqualTo(local.getId());
            assertThat(stored.getRole()).isEqualTo(local.getRole());
            assertThat(stored.getPasswordHash()).isEqualTo(local.getPasswordHash());
            assertThat(stored.isEnabled()).isFalse();
        });
    }

    @Test
    void primaryKeyConflictWithDifferentEmailStillFails() {
        var candidate = existingUser(tenant);
        candidate.setEmail("another@example.test");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                users.insertProvisionedUser(candidate)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isPresent();
        assertThat(users.countByTenantId(tenant)).isOne();
    }
}
