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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderCatalogueEditor;
import ai.evacortex.nyravio.llm.ProviderCatalogueService;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderConnectionRequest;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ProviderIdentityPostgresTest extends PostgresIntegrationTestBase {
    @Autowired ProviderCatalogueEditor editor;
    @Autowired ProviderCatalogueService catalogue;
    @Autowired ModelRepository models;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;

    private String tenant() {
        String id = UUID.randomUUID().toString();
        tenants.save(new Tenant(id, "Provider test"));
        TenantContext.set(id);
        return id;
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private ProviderConnectionRequest request(int port) {
        return new ProviderConnectionRequest(ProviderType.LOCAL, "http://localhost:" + port,
                null, AuthStrategy.NONE, true, null, null, null, null);
    }

    @Autowired ai.evacortex.nyravio.model.ModelService modelService;

    @Test
    void delegatedWritersCannotUnlockOrRemoveAnAdministratorLockedModel() {
        String tenant = tenant();
        String owner = users.save(new User(tenant, tenant + "@example.test", "Owner", "hash", Role.ADMIN)).getId();
        String writer = users.save(new User(tenant, "writer-" + tenant + "@example.test", "Writer", "hash", Role.USER)).getId();
        var model = new RegisteredModel(tenant, owner, "Writer", "base");
        model.setLocked(true);
        models.save(model);
        var unlock = new tools.jackson.databind.ObjectMapper().readValue(
                "{\"locked\":false}", ai.evacortex.nyravio.model.UpdateModelRequest.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> modelService.updateModel(model.getId(), tenant, writer, Role.USER, unlock))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> modelService.softDeleteModel(model.getId(), tenant, writer, Role.USER))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(models.findByIdAndTenantId(model.getId(), tenant).orElseThrow().isLocked()).isTrue();
        assertThat(modelService.updateModel(model.getId(), tenant, owner, Role.ADMIN, unlock).isLocked()).isFalse();
    }

    @Test
    void aliasAndRestorableDependenciesSurviveCatalogueChanges() {
        String tenant = tenant();
        String owner = users.save(new User(tenant, tenant + "@example.test", "Owner", "hash", Role.ADMIN)).getId();
        var named = new ProviderConnectionRequest(ProviderType.LOCAL, "http://localhost:8001",
                null, AuthStrategy.NONE, true, null, null, null, null, false, "Office");
        editor.create(named, owner);
        editor.create(request(8002), owner);
        editor.update(0, request(8001), owner);
        assertThat(catalogue.getCatalogue().getFirst().connectionName()).isEqualTo("Office");
        var model = new RegisteredModel(tenant, owner, "Writer", "base");
        model.setProviderConnectionId("0");
        models.save(model);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> editor.delete(0, owner))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        model.setDeleted(true);
        models.save(model);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> editor.delete(0, owner))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        modelService.reassign(tenant, owner, model.getId(), "0", 1);
        assertThat(editor.delete(0, owner)).isTrue();
        assertThat(modelService.restoreModel(model.getId(), tenant, owner, Role.ADMIN).getProviderConnectionId()).isEqualTo("1");
    }

    @Test
    void legacyCatalogueReservesDeletedModelReferencesEvenWhenEmptied() {
        String tenant = tenant();
        var owner = users.save(new User(tenant, tenant + "@example.test", "Owner", "hash", Role.ADMIN));
        catalogue.saveCatalogue(List.of(new ProviderConnection(ProviderType.LOCAL, 3,
                "http://localhost:8000", "old", AuthStrategy.BEARER_TOKEN, true,
                null, null, null, null)), owner.getId());
        var deleted = new RegisteredModel(tenant, owner.getId(), "Hidden", "base");
        deleted.setProviderConnectionId("9");
        deleted.setDeleted(true);
        models.save(deleted);
        assertThat(editor.delete(3, owner.getId())).isTrue();
        assertThat(catalogue.getCatalogue()).isEmpty();
        var replacement = editor.create(request(8001), owner.getId());
        assertThat(replacement.connectionIndex()).isEqualTo(10);
        assertThat(catalogue.getCatalogue().getFirst().credential()).isNull();
        deleted.setDeleted(false);
        models.save(deleted);
        assertThat(catalogue.availableBindings().test("9", "base")).isFalse();
        TenantContext.clear();
        tenant();
        assertThat(editor.create(request(8002), "actor").connectionIndex()).isZero();
    }

    @Test
    void concurrentCreatesAndEditsRetainAllCommittedConnections() throws Exception {
        String tenant = tenant();
        var barrier = new CyclicBarrier(4);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int round = 0; round < 2; round++) {
                int offset = round * 4;
                var writes = java.util.stream.IntStream.range(0, 4).mapToObj(i -> executor.submit(() -> {
                    TenantContext.set(tenant);
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        if (offset > 0 && i == 0) return editor.update(0, request(9000), "actor").orElseThrow();
                        return editor.create(request(8000 + offset + i), "actor");
                    } finally {
                        TenantContext.clear();
                    }
                })).toList();
                for (var write : writes) write.get(30, TimeUnit.SECONDS);
            }
        }
        assertThat(catalogue.getCatalogue()).extracting(ProviderConnection::connectionIndex)
                .containsExactly(0, 1, 2, 3, 4, 5, 6);
        assertThat(catalogue.getCatalogue().getFirst().baseUrl()).isEqualTo("http://localhost:9000");
        assertThat(editor.delete(3, "actor")).isTrue();
        for (var connection : catalogue.getCatalogue()) editor.delete(connection.connectionIndex(), "actor");
        assertThat(editor.create(request(9001), "actor").connectionIndex()).isEqualTo(7);
    }
}
