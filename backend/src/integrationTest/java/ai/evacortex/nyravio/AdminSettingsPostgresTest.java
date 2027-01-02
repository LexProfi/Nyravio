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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.admin.AdminConfigRequest;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigMutations;
import ai.evacortex.nyravio.admin.ConfigValidationException;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.toolserver.HealthStatus;
import ai.evacortex.nyravio.toolserver.ToolServerAdminService;
import ai.evacortex.nyravio.toolserver.ToolServerCatalogueService;
import ai.evacortex.nyravio.toolserver.ToolServerNotFoundException;
import ai.evacortex.nyravio.toolserver.ToolServerProtocol;
import ai.evacortex.nyravio.toolserver.ToolServerRequest;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class AdminSettingsPostgresTest extends PostgresIntegrationTestBase {
    @Autowired ConfigMutations service;
    @Autowired AdminConfigService config;
    @Autowired PlatformTransactionManager transactions;
    @Autowired TenantRepository tenants;
    @Autowired AuditService audit;
    @Autowired ObjectMapper mapper;

    @Autowired ToolServerAdminService tools;
    @Autowired ToolServerCatalogueService catalogue;

    private ToolServerRequest server(String name) {
        return new ToolServerRequest(name, ToolServerProtocol.STRUCTURED,
                "https://example.test/" + name, null, null, null, true, null, null, null);
    }

    @Test
    void delayedChecksMergeOnlyIntoUnchangedServers() {
        String tenant = tenant();
        var first = tools.createServer(tenant, "owner", server("first"));
        var second = tools.createServer(tenant, "owner", server("second"));
        var checked = tools.getServer(first.id());
        tools.updateServer(tenant, "owner", second.id(), server("renamed"));
        catalogue.recordHealth(checked, HealthStatus.HEALTHY, Instant.now(), "owner");
        assertThat(tools.getServer(first.id()).healthStatus()).isEqualTo(HealthStatus.HEALTHY);
        assertThat(tools.getServer(second.id()).displayName()).isEqualTo("renamed");
        var pending = tools.getServer(first.id());
        tools.updateServer(tenant, "owner", first.id(), server("changed"));
        assertThatThrownBy(() -> catalogue.recordHealth(pending, HealthStatus.HEALTHY, Instant.now(), "owner"))
                .isInstanceOf(ConflictException.class);
        assertThat(tools.getServer(first.id()).healthStatus()).isEqualTo(HealthStatus.UNKNOWN);
        tools.deleteServer(tenant, "owner", first.id());
        assertThatThrownBy(() -> catalogue.recordHealth(pending, HealthStatus.HEALTHY, Instant.now(), "owner"))
                .isInstanceOf(ToolServerNotFoundException.class);
        assertThat(tools.listServers()).hasSize(1);
    }

    private String tenant() {
        String id = UUID.randomUUID().toString();
        tenants.save(new Tenant(id, "Settings test"));
        TenantContext.set(id);
        return id;
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void resetAndMandatoryHistoryShareRollbackAndTenantScope() {
        String tenant = tenant();
        var request = new AdminConfigRequest(mapper.createObjectNode().put("resultCount", 4), null, "absent");
        var unknown = service.update("unknown", request, "owner");
        assertThat(service.reset("unknown", "owner", unknown.version())).isEmpty();
        assertThat(config.read("unknown")).isPresent();
        var current = service.update("web_search", request, "owner");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            service.reset("web_search", "owner", current.version());
            tx.setRollbackOnly();
        });
        assertThat(config.read("web_search")).isPresent();
        assertThat(audit.recentHistory(tenant, AuditResourceType.SETTING, "web_search")).hasSize(1);
        tenant();
        assertThat(config.read("web_search")).isEmpty();
        TenantContext.set(tenant);
        for (int i = 0; i < 2; ++i) {
            assertThat(service.reset("web_search", "owner", i == 0 ? current.version() : "absent").orElseThrow().value()
                    .path("resultCount").asInt()).isEqualTo(5);
        }
        assertThat(config.read("web_search")).isEmpty();
        assertThat(audit.recentHistory(tenant, AuditResourceType.SETTING, "web_search")).hasSize(2);
    }

    @Test
    void oneWriterCanConsumeEachRevision() throws Exception {
        String tenant = tenant();
        var request = new AdminConfigRequest(mapper.createObjectNode().put("resultCount", 4), null, "absent");
        var entry = service.update("web_search", request, "owner");
        String version = entry.version();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
                TenantContext.set(tenant);
                try {
                    if (i == 0) service.reset("web_search", "owner", version);
                    else service.update("web_search", new AdminConfigRequest(request.value(), null, version), "owner");
                    return true;
                } catch (ConflictException stale) {
                    return false;
                } finally {
                    TenantContext.clear();
                }
            })).toList();
            assertThat(results.getFirst().get(10, TimeUnit.SECONDS))
                    .isNotEqualTo(results.getLast().get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void rejectsInvalidNumbersBeforePersistence() {
        tenant();
        for (String invalid : java.util.List.of("0", "21", "1.5", "null", "2147483648", "\"7abc\"")) {
            var body = mapper.readTree("{\"resultCount\":" + invalid + "}");
            assertThatThrownBy(() -> service.update("web_search", new AdminConfigRequest(body, null, "absent"), "owner"))
                    .isInstanceOf(ConfigValidationException.class);
        }
        assertThat(config.read("web_search")).isEmpty();
    }

    @Test
    void recreatedSettingsRejectOldAndMissingRevisionsWithoutAudit() {
        String tenant = tenant();
        var value = mapper.createObjectNode().put("resultCount", 4);
        var create = new AdminConfigRequest(value, null, "absent");
        String key = "web_search";
        var old = service.update(key, create, "owner");
        service.delete(key, "owner", old.version());
        var current = service.update(key, create, "owner");
        assertThat(current.version()).isNotEqualTo(old.version());
        for (String invalid : new String[]{null, "", " ", "bogus"}) {
            assertThatThrownBy(() -> service.delete(key, "other", invalid)).isInstanceOf(ConfigValidationException.class);
            assertThatThrownBy(() -> service.reset(key, "other", invalid)).isInstanceOf(ConfigValidationException.class);
            assertThatThrownBy(() -> service.update(key, new AdminConfigRequest(value, null, invalid), "other"))
                    .isInstanceOf(ConfigValidationException.class);
        }
        assertThatThrownBy(() -> service.delete(key, "other", old.version())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.reset(key, "other", old.version())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.update(key, create, "other")).isInstanceOf(ConflictException.class);
        assertThat(config.readEntry(key).orElseThrow().getRevision()).isEqualTo(current.version());
        assertThat(audit.recentHistory(tenant, AuditResourceType.SETTING, key)).hasSize(3);
    }

    @Test
    void competingCreatesCannotBothConsumeAbsence() throws Exception {
        String tenant = tenant();
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var writes = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
                TenantContext.set(tenant);
                try {
                    start.await(5, TimeUnit.SECONDS);
                    service.update("web_search", new AdminConfigRequest(
                            mapper.createObjectNode().put("resultCount", i + 2), null, "absent"), "owner");
                    return true;
                } catch (ConflictException stale) {
                    return false;
                } finally {
                    TenantContext.clear();
                }
            })).toList();
            assertThat(writes.getFirst().get(10, TimeUnit.SECONDS))
                    .isNotEqualTo(writes.getLast().get(10, TimeUnit.SECONDS));
        }
        assertThat(audit.recentHistory(tenant, AuditResourceType.SETTING, "web_search")).hasSize(1);
    }

    @Test
    void providerChangeCannotReuseEncryptedSearchCredentials() {
        tenant();
        String key = "web_search";
        var initial = mapper.createObjectNode().put("provider", "tavily").put("credential", "env:SYNTHETIC")
                .put("enabled", true).put("toolModeEnabled", true);
        var saved = service.update(key, new AdminConfigRequest(initial, null, "absent"), "owner");
        var change = mapper.createObjectNode().put("provider", "brave");
        assertThatThrownBy(() -> service.update(key, new AdminConfigRequest(change, null, saved.version()), "owner"))
                .isInstanceOf(ConfigValidationException.class);
        assertThat(config.read(key).orElseThrow().path("provider").asString()).isEqualTo("tavily");
        change.put("enabled", false);
        service.update(key, new AdminConfigRequest(change, null, saved.version()), "owner");
        assertThat(config.read(key).orElseThrow().has("credential")).isFalse();
    }

    @Autowired
    private ai.evacortex.nyravio.websearch.WebSearchService search;

    @Test
    void savedIntegrationNeverImplicitlyEnablesModelSearch() {
        tenant();
        String version = "absent";
        for (boolean enabled : new boolean[]{false, true}) {
            for (boolean allow : new boolean[]{true, false}) {
                var value = mapper.createObjectNode().put("provider", "searxng")
                        .put("selfHostedUrl", "https://example.org").put("enabled", enabled).put("toolModeEnabled", allow);
                version = service.update("web_search", new AdminConfigRequest(value, null, version), "owner").version();
                var saved = search.resolveConfig();
                assertThat(saved.enabled()).isEqualTo(enabled);
                assertThat(saved.toolModeEnabled()).isEqualTo(allow);
                assertThat(search.available(saved)).isEqualTo(enabled && allow);
            }
        }
        service.reset("web_search", "owner", version);
        assertThat(search.resolveConfig().usable()).isFalse();
    }
}
