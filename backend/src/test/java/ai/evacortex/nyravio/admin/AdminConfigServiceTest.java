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
package ai.evacortex.nyravio.admin;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@ActiveProfiles("test")
class AdminConfigServiceTest {

    @Autowired
    private AdminConfigService configService;

    @Autowired
    private AdminConfigRepository configRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        configRepository.deleteAll();
    }

    @Test
    void writeCreatesNewEntry() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("enabled", true);
        value.put("threshold", 42);

        configService.write("feature.flags", value, "admin");

        Optional<JsonNode> result = configService.read("feature.flags");
        assertThat(result).isPresent();
        assertThat(result.get().get("enabled").asBoolean()).isTrue();
        assertThat(result.get().get("threshold").asInt()).isEqualTo(42);
    }

    @Test
    void writeDeepMergesExistingFields() {
        ObjectNode initial = objectMapper.createObjectNode();
        initial.put("alpha", 1);
        initial.put("beta", 2);
        configService.write("merge.test", initial, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        update.put("beta", 99);
        update.put("gamma", 3);
        configService.write("merge.test", update, "admin");

        JsonNode result = configService.read("merge.test").orElseThrow();
        assertThat(result.get("alpha").asInt()).isEqualTo(1);   // preserved
        assertThat(result.get("beta").asInt()).isEqualTo(99);    // overwritten
        assertThat(result.get("gamma").asInt()).isEqualTo(3);    // added
    }

    @Test
    void writeDeepMergesNestedObjects() {
        ObjectNode initial = objectMapper.createObjectNode();
        ObjectNode nested = objectMapper.createObjectNode();
        nested.put("a", 1);
        nested.put("b", 2);
        initial.set("nested", nested);
        configService.write("deep.test", initial, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode nestedUpdate = objectMapper.createObjectNode();
        nestedUpdate.put("b", 99);
        nestedUpdate.put("c", 3);
        update.set("nested", nestedUpdate);
        configService.write("deep.test", update, "admin");

        JsonNode result = configService.read("deep.test").orElseThrow();
        JsonNode resultNested = result.get("nested");
        assertThat(resultNested.get("a").asInt()).isEqualTo(1);   // preserved
        assertThat(resultNested.get("b").asInt()).isEqualTo(99);  // overwritten
        assertThat(resultNested.get("c").asInt()).isEqualTo(3);   // added
    }

    @Test
    void writeReplacesArraysWholesale() {
        ObjectNode initial = objectMapper.createObjectNode();
        initial.putArray("tags").add("old1").add("old2");
        configService.write("array.test", initial, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        update.putArray("tags").add("new1");
        configService.write("array.test", update, "admin");

        JsonNode result = configService.read("array.test").orElseThrow();
        assertThat(result.get("tags")).hasSize(1);
        assertThat(result.get("tags").get(0).stringValue()).isEqualTo("new1");
    }

    @Test
    void readReturnsEmptyForNonexistentKey() {
        Optional<JsonNode> result = configService.read("nonexistent.key");
        assertThat(result).isEmpty();
    }

    @Test
    void deleteRemovesEntry() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("x", 1);
        configService.write("to.delete", value, "admin");

        configService.delete("to.delete");

        assertThat(configService.read("to.delete")).isEmpty();
    }

    @Test
    void readAllReturnsAllEntriesForTenant() {
        ObjectNode v1 = objectMapper.createObjectNode();
        v1.put("a", 1);
        ObjectNode v2 = objectMapper.createObjectNode();
        v2.put("b", 2);

        configService.write("key1", v1, "admin");
        configService.write("key2", v2, "admin");

        List<AdminConfigEntry> all = configService.readAll();
        assertThat(all).hasSize(2);
    }

    @Test
    void tenantIsolationEnforced() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("secret", "tenant-a-data");
        configService.write("isolated.key", value, "admin");

        TenantContext.clear();
        TenantContext.set("other-tenant");

        assertThat(configService.read("isolated.key")).isEmpty();
    }

    @Test
    void writeRecordsUpdatedByAndTimestamp() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("x", 1);
        AdminConfigEntry entry = configService.write("meta.test", value, "operator@acme.com");

        assertThat(entry.getUpdatedBy()).isEqualTo("operator@acme.com");
        assertThat(entry.getUpdatedAt()).isNotNull();
    }
}
