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
