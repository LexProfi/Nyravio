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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@ActiveProfiles("test")
class AdminConfigServiceTest {

    @TestConfiguration
    static class EventCaptureConfig {
        @Bean
        ConfigEventCapture configEventCapture() {
            return new ConfigEventCapture();
        }
    }

    static class ConfigEventCapture {
        final List<ConfigUpdatedEvent> events = new ArrayList<>();

        @EventListener
        void onConfigUpdated(ConfigUpdatedEvent event) {
            events.add(event);
        }

        void clear() { events.clear(); }
    }

    @Autowired
    private AdminConfigService configService;

    @Autowired
    private AdminConfigRepository configRepository;

    @Autowired
    private AdminConfigDefaultsRegistry defaultsRegistry;

    @Autowired
    private ConfigEventCapture eventCapture;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdminConfigEncryption encryption;

    @Autowired
    private MemoryModuleConfigResolver memoryConfigResolver;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
        eventCapture.clear();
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

    // --- parseJson safety ---

    @Test
    void parseJsonReturnsEmptyObjectForMalformedJson() {
        JsonNode result = configService.parseJson("not valid json {{{");
        assertThat(result.isObject()).isTrue();
        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    void parseJsonReturnsEmptyObjectForNull() {
        JsonNode result = configService.parseJson(null);
        assertThat(result.isObject()).isTrue();
        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    void parseJsonReturnsEmptyObjectForBlank() {
        JsonNode result = configService.parseJson("   ");
        assertThat(result.isObject()).isTrue();
    }

    @Test
    void parseJsonParsesValidJson() {
        JsonNode result = configService.parseJson("{\"a\":1}");
        assertThat(result.get("a").asInt()).isEqualTo(1);
    }

    // --- readWithDefaults ---

    @Test
    void readWithDefaultsReturnsDefaultsWhenNoStoredValue() {
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("color", "blue");
        defaults.put("size", 10);
        defaultsRegistry.register("theme.config", () -> defaults);

        Optional<JsonNode> result = configService.readWithDefaults("theme.config");

        assertThat(result).isPresent();
        assertThat(result.get().get("color").stringValue()).isEqualTo("blue");
        assertThat(result.get().get("size").asInt()).isEqualTo(10);
    }

    @Test
    void readWithDefaultsMergesStoredValueOnTopOfDefaults() {
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("color", "blue");
        defaults.put("size", 10);
        defaults.put("shape", "circle");
        defaultsRegistry.register("visual.config", () -> defaults);

        ObjectNode override = objectMapper.createObjectNode();
        override.put("color", "red");
        configService.write("visual.config", override, "admin");

        Optional<JsonNode> result = configService.readWithDefaults("visual.config");

        assertThat(result).isPresent();
        assertThat(result.get().get("color").stringValue()).isEqualTo("red");
        assertThat(result.get().get("size").asInt()).isEqualTo(10);
        assertThat(result.get().get("shape").stringValue()).isEqualTo("circle");
    }

    @Test
    void readWithDefaultsReturnsStoredValueWhenNoDefaultsRegistered() {
        ObjectNode stored = objectMapper.createObjectNode();
        stored.put("key", "value");
        configService.write("custom.only", stored, "admin");

        Optional<JsonNode> result = configService.readWithDefaults("custom.only");

        assertThat(result).isPresent();
        assertThat(result.get().get("key").stringValue()).isEqualTo("value");
    }

    @Test
    void readWithDefaultsReturnsEmptyWhenNeitherExist() {
        Optional<JsonNode> result = configService.readWithDefaults("nonexistent.config");
        assertThat(result).isEmpty();
    }

    // --- ConfigUpdatedEvent ---

    @Test
    void writePublishesConfigUpdatedEvent() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("x", 1);
        configService.write("event.test", value, "admin");

        assertThat(eventCapture.events).hasSize(1);
        ConfigUpdatedEvent event = eventCapture.events.getFirst();
        assertThat(event.getTenantId()).isEqualTo("test-tenant");
        assertThat(event.getConfigKey()).isEqualTo("event.test");
        assertThat(event.getAction()).isEqualTo(ConfigUpdatedEvent.Action.UPDATED);
    }

    // --- readLayered (per-model overrides) ---

    @Test
    void readLayeredReturnsDefaultsWhenNoStoredValues() {
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("temperature", 0.7);
        defaults.put("maxTokens", 4096);
        defaultsRegistry.register("llm.params", () -> defaults);

        Optional<JsonNode> result = configService.readLayered("llm.params", "gpt-4o");

        assertThat(result).isPresent();
        assertThat(result.get().get("temperature").asDouble()).isEqualTo(0.7);
        assertThat(result.get().get("maxTokens").asInt()).isEqualTo(4096);
    }

    @Test
    void readLayeredMergesGlobalOnTopOfDefaults() {
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("temperature", 0.7);
        defaults.put("maxTokens", 4096);
        defaultsRegistry.register("llm.global", () -> defaults);

        ObjectNode globalOverride = objectMapper.createObjectNode();
        globalOverride.put("temperature", 0.9);
        configService.write("llm.global", globalOverride, "admin");

        Optional<JsonNode> result = configService.readLayered("llm.global", "gpt-4o");

        assertThat(result).isPresent();
        assertThat(result.get().get("temperature").asDouble()).isEqualTo(0.9);
        assertThat(result.get().get("maxTokens").asInt()).isEqualTo(4096);
    }

    @Test
    void readLayeredMergesModelOverrideOnTopOfGlobal() {
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("temperature", 0.7);
        defaults.put("maxTokens", 4096);
        defaults.put("topP", 1.0);
        defaultsRegistry.register("llm.layered", () -> defaults);

        ObjectNode globalOverride = objectMapper.createObjectNode();
        globalOverride.put("temperature", 0.9);
        configService.write("llm.layered", globalOverride, "admin");

        ObjectNode modelOverride = objectMapper.createObjectNode();
        modelOverride.put("maxTokens", 8192);
        configService.write("llm.layered.model.gpt-4o", modelOverride, "admin");

        Optional<JsonNode> result = configService.readLayered("llm.layered", "GPT-4o");

        assertThat(result).isPresent();
        assertThat(result.get().get("temperature").asDouble()).isEqualTo(0.9);  // from global
        assertThat(result.get().get("maxTokens").asInt()).isEqualTo(8192);      // from model
        assertThat(result.get().get("topP").asDouble()).isEqualTo(1.0);         // from defaults
    }

    @Test
    void readLayeredNormalizesModelId() {
        ObjectNode modelOverride = objectMapper.createObjectNode();
        modelOverride.put("streaming", false);
        configService.write("llm.norm.model.claude-3-opus", modelOverride, "admin");

        Optional<JsonNode> result = configService.readLayered("llm.norm", "  Claude-3-Opus  ");

        assertThat(result).isPresent();
        assertThat(result.get().get("streaming").asBoolean()).isFalse();
    }

    @Test
    void readLayeredReturnsEmptyWhenNothingExists() {
        Optional<JsonNode> result = configService.readLayered("nonexistent.layered", "any-model");
        assertThat(result).isEmpty();
    }

    @Test
    void normalizeModelIdHandlesEdgeCases() {
        assertThat(AdminConfigService.normalizeModelId(null)).isEmpty();
        assertThat(AdminConfigService.normalizeModelId("  GPT-4o  ")).isEqualTo("gpt-4o");
        assertThat(AdminConfigService.normalizeModelId("Claude-3-Opus")).isEqualTo("claude-3-opus");
    }

    @Test
    void deletePublishesConfigUpdatedEvent() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("x", 1);
        configService.write("delete.event", value, "admin");
        eventCapture.clear();

        configService.delete("delete.event");

        assertThat(eventCapture.events).hasSize(1);
        ConfigUpdatedEvent event = eventCapture.events.getFirst();
        assertThat(event.getTenantId()).isEqualTo("test-tenant");
        assertThat(event.getConfigKey()).isEqualTo("delete.event");
        assertThat(event.getAction()).isEqualTo(ConfigUpdatedEvent.Action.DELETED);
    }

    // --- encryptSecretFields: array and nested traversal ---

    @Test
    void encryptSecretFieldsEncryptsInsideArrayElements() {
        encryption.registerSecretField("catalogue.providers.credential");

        ObjectNode provider1 = objectMapper.createObjectNode();
        provider1.put("name", "openai");
        provider1.put("credential", "sk-secret-1");

        ObjectNode provider2 = objectMapper.createObjectNode();
        provider2.put("name", "anthropic");
        provider2.put("credential", "sk-secret-2");

        ArrayNode providers = objectMapper.createArrayNode();
        providers.add(provider1);
        providers.add(provider2);

        ObjectNode root = objectMapper.createObjectNode();
        root.set("providers", providers);

        JsonNode result = configService.encryptSecretFields("catalogue", root);

        // Names must remain plaintext
        assertThat(result.get("providers").get(0).get("name").asString())
                .isEqualTo("openai");
        assertThat(result.get("providers").get(1).get("name").asString())
                .isEqualTo("anthropic");

        // Credentials must be encrypted
        String enc1 = result.get("providers").get(0).get("credential").asString();
        String enc2 = result.get("providers").get(1).get("credential").asString();
        assertThat(encryption.isEncrypted(enc1)).isTrue();
        assertThat(encryption.isEncrypted(enc2)).isTrue();
        assertThat(encryption.decrypt(enc1)).isEqualTo("sk-secret-1");
        assertThat(encryption.decrypt(enc2)).isEqualTo("sk-secret-2");
    }

    @Test
    void encryptSecretFieldsEncryptsNestedObjectFields() {
        encryption.registerSecretField("deep.nested.inner.secret");

        ObjectNode inner = objectMapper.createObjectNode();
        inner.put("secret", "my-password");
        inner.put("label", "visible");

        ObjectNode nested = objectMapper.createObjectNode();
        nested.set("inner", inner);

        ObjectNode root = objectMapper.createObjectNode();
        root.set("nested", nested);

        JsonNode result = configService.encryptSecretFields("deep", root);

        assertThat(result.get("nested").get("inner").get("label").asString())
                .isEqualTo("visible");

        String encrypted = result.get("nested").get("inner").get("secret").asString();
        assertThat(encryption.isEncrypted(encrypted)).isTrue();
        assertThat(encryption.decrypt(encrypted)).isEqualTo("my-password");
    }

    @Test
    void encryptSecretFieldsSkipsAlreadyEncryptedValues() {
        encryption.registerSecretField("skip.test.credential");

        String preEncrypted = encryption.encrypt("original-value");

        ObjectNode root = objectMapper.createObjectNode();
        root.put("credential", preEncrypted);

        JsonNode result = configService.encryptSecretFields("skip.test", root);

        // Value should not be double-encrypted
        String resultValue = result.get("credential").asString();
        assertThat(resultValue).isEqualTo(preEncrypted);
        assertThat(encryption.decrypt(resultValue)).isEqualTo("original-value");
    }

    @Test
    void maskSecretFieldsMasksArrayElementSecrets() {
        encryption.registerSecretField("mask.arr.providers.apiKey");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("name", "svc-a");
        p1.put("apiKey", encryption.encrypt("real-key"));

        ArrayNode providers = objectMapper.createArrayNode();
        providers.add(p1);

        ObjectNode root = objectMapper.createObjectNode();
        root.set("providers", providers);

        JsonNode masked = configService.maskSecretFields("mask.arr", root);

        assertThat(masked.get("providers").get(0).get("name").asString())
                .isEqualTo("svc-a");
        // Sentinel object instead of "******" string
        JsonNode apiKeyNode = masked.get("providers").get(0).get("apiKey");
        assertThat(apiKeyNode.isObject()).isTrue();
        assertThat(apiKeyNode.get("$secret").asString()).isEqualTo("redacted");
    }

    // --- resolveSecretSentinels ---

    @Test
    void resolveSecretSentinelsPreservesExistingOnKeep() {
        encryption.registerSecretField("sentinel.test.credential");

        ObjectNode existing = objectMapper.createObjectNode();
        existing.put("credential", encryption.encrypt("real-secret"));
        existing.put("name", "my-service");
        configService.write("sentinel.test", existing, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode sentinel = objectMapper.createObjectNode();
        sentinel.put("$secret", "keep");
        update.set("credential", sentinel);
        update.put("name", "renamed-service");
        configService.write("sentinel.test", update, "admin");

        JsonNode result = configService.read("sentinel.test").orElseThrow();
        assertThat(result.get("name").asString()).isEqualTo("renamed-service");
        // credential preserved — still encrypted
        String cred = result.get("credential").asString();
        assertThat(encryption.isEncrypted(cred)).isTrue();
        assertThat(encryption.decrypt(cred)).isEqualTo("real-secret");
    }

    @Test
    void resolveSecretSentinelsPreservesExistingOnRedacted() {
        encryption.registerSecretField("sentinel.redact.credential");

        ObjectNode existing = objectMapper.createObjectNode();
        existing.put("credential", encryption.encrypt("original"));
        configService.write("sentinel.redact", existing, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode sentinel = objectMapper.createObjectNode();
        sentinel.put("$secret", "redacted");
        update.set("credential", sentinel);
        configService.write("sentinel.redact", update, "admin");

        JsonNode result = configService.read("sentinel.redact").orElseThrow();
        String cred = result.get("credential").asString();
        assertThat(encryption.decrypt(cred)).isEqualTo("original");
    }

    @Test
    void resolveSecretSentinelsClearsOnClear() {
        encryption.registerSecretField("sentinel.clear.credential");

        ObjectNode existing = objectMapper.createObjectNode();
        existing.put("credential", encryption.encrypt("to-clear"));
        configService.write("sentinel.clear", existing, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode sentinel = objectMapper.createObjectNode();
        sentinel.put("$secret", "clear");
        update.set("credential", sentinel);
        configService.write("sentinel.clear", update, "admin");

        JsonNode result = configService.read("sentinel.clear").orElseThrow();
        assertThat(result.get("credential").asString()).isEmpty();
    }

    @Test
    void resolveSecretSentinelsAcceptsNewPlaintext() {
        encryption.registerSecretField("sentinel.new.credential");

        ObjectNode existing = objectMapper.createObjectNode();
        existing.put("credential", encryption.encrypt("old-key"));
        configService.write("sentinel.new", existing, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        update.put("credential", "brand-new-key");
        configService.write("sentinel.new", update, "admin");

        JsonNode result = configService.read("sentinel.new").orElseThrow();
        String cred = result.get("credential").asString();
        assertThat(encryption.isEncrypted(cred)).isTrue();
        assertThat(encryption.decrypt(cred)).isEqualTo("brand-new-key");
    }

    @Test
    void resolveSecretSentinelsHandlesRootLevelArray() {
        encryption.registerSecretField("arr.root.credential");

        // Write initial array via raw JSON
        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("name", "provider-a");
        p1.put("credential", "secret-a");
        ObjectNode p2 = objectMapper.createObjectNode();
        p2.put("name", "provider-b");
        p2.put("credential", "secret-b");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        initial.add(p2);

        // Write directly to exercise root-level array path
        configService.write("arr.root", initial, "admin");

        // Now update: keep first credential, clear second
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("name", "provider-a-renamed");
        ObjectNode keepSentinel = objectMapper.createObjectNode();
        keepSentinel.put("$secret", "keep");
        u1.set("credential", keepSentinel);

        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("name", "provider-b");
        ObjectNode clearSentinel = objectMapper.createObjectNode();
        clearSentinel.put("$secret", "clear");
        u2.set("credential", clearSentinel);

        ArrayNode updateArray = objectMapper.createArrayNode();
        updateArray.add(u1);
        updateArray.add(u2);

        configService.write("arr.root", updateArray, "admin");

        JsonNode result = configService.read("arr.root").orElseThrow();
        assertThat(result.isArray()).isTrue();
        // First element: credential preserved and encrypted
        String cred0 = result.get(0).get("credential").asString();
        assertThat(encryption.isEncrypted(cred0)).isTrue();
        assertThat(encryption.decrypt(cred0)).isEqualTo("secret-a");
        assertThat(result.get(0).get("name").asString()).isEqualTo("provider-a-renamed");

        // Second element: credential cleared
        assertThat(result.get(1).get("credential").asString()).isEmpty();
    }

    // --- Identity-based array element matching ---

    @Test
    void identityMatchingPreservesSecretsOnReorderTwoElements() {
        encryption.registerSecretField("id.reorder2.credential");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("id", "provider-alpha");
        p1.put("credential", "secret-alpha");
        ObjectNode p2 = objectMapper.createObjectNode();
        p2.put("id", "provider-beta");
        p2.put("credential", "secret-beta");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        initial.add(p2);
        configService.write("id.reorder2", initial, "admin");

        // Reorder: beta first, alpha second — both keep credentials
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "provider-beta");
        u1.set("credential", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("id", "provider-alpha");
        u2.set("credential", keepSentinel());

        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        update.add(u2);
        configService.write("id.reorder2", update, "admin");

        JsonNode result = configService.read("id.reorder2").orElseThrow();
        assertThat(result.isArray()).isTrue();
        // beta at index 0 must have beta's secret
        assertThat(encryption.decrypt(result.get(0).get("credential").asString()))
                .isEqualTo("secret-beta");
        // alpha at index 1 must have alpha's secret
        assertThat(encryption.decrypt(result.get(1).get("credential").asString()))
                .isEqualTo("secret-alpha");
    }

    @Test
    void identityMatchingPreservesSecretsOnReorderThreeElements() {
        encryption.registerSecretField("id.reorder3.credential");

        ArrayNode initial = objectMapper.createArrayNode();
        for (String name : List.of("a", "b", "c")) {
            ObjectNode p = objectMapper.createObjectNode();
            p.put("id", name);
            p.put("credential", "secret-" + name);
            initial.add(p);
        }
        configService.write("id.reorder3", initial, "admin");

        // Reorder: c, a, b
        ArrayNode update = objectMapper.createArrayNode();
        for (String name : List.of("c", "a", "b")) {
            ObjectNode u = objectMapper.createObjectNode();
            u.put("id", name);
            u.set("credential", keepSentinel());
            update.add(u);
        }
        configService.write("id.reorder3", update, "admin");

        JsonNode result = configService.read("id.reorder3").orElseThrow();
        assertThat(encryption.decrypt(result.get(0).get("credential").asString()))
                .isEqualTo("secret-c");
        assertThat(encryption.decrypt(result.get(1).get("credential").asString()))
                .isEqualTo("secret-a");
        assertThat(encryption.decrypt(result.get(2).get("credential").asString()))
                .isEqualTo("secret-b");
    }

    @Test
    void identityMatchingHandlesElementDeletion() {
        encryption.registerSecretField("id.delete.credential");

        ArrayNode initial = objectMapper.createArrayNode();
        for (String name : List.of("keep-me", "delete-me")) {
            ObjectNode p = objectMapper.createObjectNode();
            p.put("id", name);
            p.put("credential", "secret-" + name);
            initial.add(p);
        }
        configService.write("id.delete", initial, "admin");

        // Update with only one element — the other is deleted
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "keep-me");
        u1.set("credential", keepSentinel());
        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        configService.write("id.delete", update, "admin");

        JsonNode result = configService.read("id.delete").orElseThrow();
        assertThat(result).hasSize(1);
        assertThat(result.get(0).get("id").asString()).isEqualTo("keep-me");
        assertThat(encryption.decrypt(result.get(0).get("credential").asString()))
                .isEqualTo("secret-keep-me");
    }

    @Test
    void identityMatchingHandlesNewElementAddition() {
        encryption.registerSecretField("id.add.credential");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("id", "existing");
        p1.put("credential", "secret-existing");
        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        configService.write("id.add", initial, "admin");

        // Add a new element alongside existing
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "existing");
        u1.set("credential", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("id", "brand-new");
        u2.put("credential", "secret-new");
        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        update.add(u2);
        configService.write("id.add", update, "admin");

        JsonNode result = configService.read("id.add").orElseThrow();
        assertThat(result).hasSize(2);
        assertThat(encryption.decrypt(result.get(0).get("credential").asString()))
                .isEqualTo("secret-existing");
        assertThat(encryption.decrypt(result.get(1).get("credential").asString()))
                .isEqualTo("secret-new");
    }

    @Test
    void identityMatchingRejectsDuplicateIdentityInExistingArray() {
        encryption.registerSecretField("id.dup.credential");

        // First write stores duplicate IDs (no existing array to check)
        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("id", "same-id");
        p1.put("credential", "secret-1");
        ObjectNode p2 = objectMapper.createObjectNode();
        p2.put("id", "same-id");
        p2.put("credential", "secret-2");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        initial.add(p2);
        configService.write("id.dup", initial, "admin");

        // Second write triggers duplicate detection on existing array
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "same-id");
        u1.set("credential", keepSentinel());
        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);

        assertThatThrownBy(() -> configService.write("id.dup", update, "admin"))
                .isInstanceOf(ConfigValidationException.class)
                .hasMessageContaining("Duplicate identity");
    }

    @Test
    void unknownSentinelOperationIsRejected() {
        encryption.registerSecretField("sentinel.unknown.credential");

        ObjectNode existing = objectMapper.createObjectNode();
        existing.put("credential", encryption.encrypt("real"));
        configService.write("sentinel.unknown", existing, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode badSentinel = objectMapper.createObjectNode();
        badSentinel.put("$secret", "inject");
        update.set("credential", badSentinel);

        assertThatThrownBy(() -> configService.write("sentinel.unknown", update, "admin"))
                .isInstanceOf(ConfigValidationException.class)
                .hasMessageContaining("Unknown secret operation");
    }

    @Test
    void noIdentityFieldsFallBackToPositionalMatching() {
        encryption.registerSecretField("id.positional.credential");

        // Elements without any identity field
        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("label", "first");
        p1.put("credential", "secret-first");
        ObjectNode p2 = objectMapper.createObjectNode();
        p2.put("label", "second");
        p2.put("credential", "secret-second");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        initial.add(p2);
        configService.write("id.positional", initial, "admin");

        // Update: keep both by position
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("label", "first-renamed");
        u1.set("credential", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("label", "second-renamed");
        u2.set("credential", keepSentinel());

        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        update.add(u2);
        configService.write("id.positional", update, "admin");

        JsonNode result = configService.read("id.positional").orElseThrow();
        assertThat(result.get(0).get("label").asString()).isEqualTo("first-renamed");
        assertThat(encryption.decrypt(result.get(0).get("credential").asString()))
                .isEqualTo("secret-first");
        assertThat(result.get(1).get("label").asString()).isEqualTo("second-renamed");
        assertThat(encryption.decrypt(result.get(1).get("credential").asString()))
                .isEqualTo("secret-second");
    }

    @Test
    void identityMatchingWorksWithNestedArray() {
        encryption.registerSecretField("id.nested.connections.credential");

        ObjectNode c1 = objectMapper.createObjectNode();
        c1.put("connectionIndex", 0);
        c1.put("credential", "nested-secret-0");
        ObjectNode c2 = objectMapper.createObjectNode();
        c2.put("connectionIndex", 1);
        c2.put("credential", "nested-secret-1");

        ArrayNode connections = objectMapper.createArrayNode();
        connections.add(c1);
        connections.add(c2);

        ObjectNode root = objectMapper.createObjectNode();
        root.set("connections", connections);
        configService.write("id.nested", root, "admin");

        // Reorder nested array: index 1 first, index 0 second
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("connectionIndex", 1);
        u1.set("credential", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("connectionIndex", 0);
        u2.set("credential", keepSentinel());

        ArrayNode updateConns = objectMapper.createArrayNode();
        updateConns.add(u1);
        updateConns.add(u2);

        ObjectNode updateRoot = objectMapper.createObjectNode();
        updateRoot.set("connections", updateConns);
        configService.write("id.nested", updateRoot, "admin");

        JsonNode result = configService.read("id.nested").orElseThrow();
        JsonNode conns = result.get("connections");
        assertThat(conns).hasSize(2);
        assertThat(encryption.decrypt(conns.get(0).get("credential").asString()))
                .isEqualTo("nested-secret-1");
        assertThat(encryption.decrypt(conns.get(1).get("credential").asString()))
                .isEqualTo("nested-secret-0");
    }

    @Test
    void identityMatchingDropsSentinelForUnmatchedElement() {
        encryption.registerSecretField("id.unmatched.credential");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("id", "real-provider");
        p1.put("credential", "real-secret");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        configService.write("id.unmatched", initial, "admin");

        // Update references a non-existent identity with keep sentinel —
        // the sentinel must be safely dropped (no secret to preserve)
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "non-existent");
        u1.set("credential", keepSentinel());

        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        configService.write("id.unmatched", update, "admin");

        JsonNode result = configService.read("id.unmatched").orElseThrow();
        assertThat(result).hasSize(1);
        assertThat(result.get(0).get("id").asString()).isEqualTo("non-existent");
        // credential field dropped — keep sentinel references nothing
        assertThat(result.get(0).has("credential")).isFalse();
    }

    @Test
    void identityMatchingUsesProviderIdField() {
        encryption.registerSecretField("id.providerid.apiKey");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("providerId", "openai");
        p1.put("apiKey", "sk-openai");
        ObjectNode p2 = objectMapper.createObjectNode();
        p2.put("providerId", "anthropic");
        p2.put("apiKey", "sk-anthropic");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        initial.add(p2);
        configService.write("id.providerid", initial, "admin");

        // Swap order
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("providerId", "anthropic");
        u1.set("apiKey", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("providerId", "openai");
        u2.set("apiKey", keepSentinel());

        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        update.add(u2);
        configService.write("id.providerid", update, "admin");

        JsonNode result = configService.read("id.providerid").orElseThrow();
        assertThat(encryption.decrypt(result.get(0).get("apiKey").asString()))
                .isEqualTo("sk-anthropic");
        assertThat(encryption.decrypt(result.get(1).get("apiKey").asString()))
                .isEqualTo("sk-openai");
    }

    @Test
    void identityMatchingRejectsDuplicateIdentityInIncomingArray() {
        encryption.registerSecretField("id.dup-incoming.credential");

        ObjectNode p1 = objectMapper.createObjectNode();
        p1.put("id", "alpha");
        p1.put("credential", "secret-alpha");

        ArrayNode initial = objectMapper.createArrayNode();
        initial.add(p1);
        configService.write("id.dup-incoming", initial, "admin");

        // Incoming array with duplicate identities
        ObjectNode u1 = objectMapper.createObjectNode();
        u1.put("id", "alpha");
        u1.set("credential", keepSentinel());
        ObjectNode u2 = objectMapper.createObjectNode();
        u2.put("id", "alpha");
        u2.put("credential", "new-secret");

        ArrayNode update = objectMapper.createArrayNode();
        update.add(u1);
        update.add(u2);
        assertThatThrownBy(() -> configService.write("id.dup-incoming", update, "admin"))
                .isInstanceOf(ConfigValidationException.class)
                .hasMessageContaining("Duplicate identity in incoming array");
    }

    @Test
    void sentinelInNonSecretFieldTreatedAsPlainValue() {
        // The sentinel object {"$secret":"keep"} should only be processed
        // in registered secret fields. In a non-secret field, it should be
        // stored as a regular JSON object.
        ObjectNode initial = objectMapper.createObjectNode();
        initial.put("name", "original");
        initial.put("description", "test");
        configService.write("sentinel.nonsecret", initial, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode sentinel = objectMapper.createObjectNode();
        sentinel.put("$secret", "keep");
        update.set("name", sentinel);  // name is NOT a secret field
        update.put("description", "updated");
        configService.write("sentinel.nonsecret", update, "admin");

        JsonNode result = configService.read("sentinel.nonsecret").orElseThrow();
        // name should contain the sentinel object as-is (not resolved)
        assertThat(result.get("name").isObject()).isTrue();
        assertThat(result.get("name").get("$secret").asString()).isEqualTo("keep");
        assertThat(result.get("description").asString()).isEqualTo("updated");
    }

    @Test
    void sentinelClearInNonSecretFieldTreatedAsPlainValue() {
        ObjectNode initial = objectMapper.createObjectNode();
        initial.put("label", "original");
        configService.write("sentinel.nonsecret2", initial, "admin");

        ObjectNode update = objectMapper.createObjectNode();
        ObjectNode sentinel = objectMapper.createObjectNode();
        sentinel.put("$secret", "clear");
        update.set("label", sentinel);  // label is NOT a secret field
        configService.write("sentinel.nonsecret2", update, "admin");

        JsonNode result = configService.read("sentinel.nonsecret2").orElseThrow();
        // label should contain the sentinel object as-is (not cleared)
        assertThat(result.get("label").isObject()).isTrue();
        assertThat(result.get("label").get("$secret").asString()).isEqualTo("clear");
    }

    // ---- readSafe / readWithDefaultsSafe ----

    @Test
    void readSafeReturnsLoadedForExistingKey() {
        ObjectNode value = objectMapper.createObjectNode();
        value.put("flag", true);
        configService.write("safe.test", value, "admin");

        ConfigResult<JsonNode> result = configService.readSafe("safe.test");
        assertThat(result).isInstanceOf(ConfigResult.Loaded.class);
        assertThat(((ConfigResult.Loaded<JsonNode>) result).value()
                .get("flag").asBoolean()).isTrue();
    }

    @Test
    void readSafeReturnsAbsentForMissingKey() {
        ConfigResult<JsonNode> result = configService.readSafe("no.such.key");
        assertThat(result).isInstanceOf(ConfigResult.Absent.class);
    }

    @Test
    void readSafeReturnsUnavailableOnInfrastructureFailure() {
        TenantContext.clear();
        ConfigResult<JsonNode> result = configService.readSafe("any.key");
        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
        assertThat(((ConfigResult.Unavailable<JsonNode>) result).reason())
                .isNotBlank();
    }

    @Test
    void readSafeReturnsUnavailableForMalformedStoredJson() {
        // Insert malformed JSON directly via repository
        AdminConfigEntry entry = new AdminConfigEntry(
                "test-tenant", "malformed.key");
        entry.setConfigValue("not valid json {{{");
        entry.setUpdatedBy("test");
        configRepository.save(entry);

        ConfigResult<JsonNode> result =
                configService.readSafe("malformed.key");

        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
        assertThat(((ConfigResult.Unavailable<JsonNode>) result).reason())
                .isEqualTo("malformed stored configuration");
    }

    @Test
    void readSafeReturnsUnavailableForEmptyStoredValue() {
        AdminConfigEntry entry = new AdminConfigEntry(
                "test-tenant", "empty.value.key");
        entry.setConfigValue("");
        entry.setUpdatedBy("test");
        configRepository.save(entry);

        ConfigResult<JsonNode> result =
                configService.readSafe("empty.value.key");

        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
        assertThat(((ConfigResult.Unavailable<JsonNode>) result).reason())
                .isEqualTo("empty stored configuration");
    }

    @Test
    void readSafeReturnsUnavailableForBlankStoredValue() {
        AdminConfigEntry entry = new AdminConfigEntry(
                "test-tenant", "blank.value.key");
        entry.setConfigValue("   ");
        entry.setUpdatedBy("test");
        configRepository.save(entry);

        ConfigResult<JsonNode> result =
                configService.readSafe("blank.value.key");

        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
        assertThat(((ConfigResult.Unavailable<JsonNode>) result).reason())
                .isEqualTo("empty stored configuration");
    }

    @Test
    void readThrowsOnUnavailableInsteadOfReturningEmpty() {
        TenantContext.clear();
        assertThatThrownBy(() -> configService.read("any.key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");
    }

    @Test
    void readWithDefaultsThrowsOnUnavailable() {
        defaultsRegistry.register("defaults.throw",
                () -> objectMapper.createObjectNode().put("x", 1));
        TenantContext.clear();
        assertThatThrownBy(() -> configService.readWithDefaults("defaults.throw"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");
    }

    @Test
    void readLayeredThrowsWhenLayerUnavailable() {
        TenantContext.clear();
        assertThatThrownBy(
                () -> configService.readLayered("llm.params", "gpt-4o"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");
    }

    @Test
    void readWithDefaultsSafeMergesDefaultsOnLoaded() {
        defaultsRegistry.register("defaults.merge",
                () -> {
                    ObjectNode d = objectMapper.createObjectNode();
                    d.put("alpha", 1);
                    d.put("beta", 2);
                    return d;
                });

        ObjectNode stored = objectMapper.createObjectNode();
        stored.put("beta", 99);
        stored.put("gamma", 3);
        configService.write("defaults.merge", stored, "admin");

        ConfigResult<JsonNode> result =
                configService.readWithDefaultsSafe("defaults.merge");
        assertThat(result).isInstanceOf(ConfigResult.Loaded.class);

        JsonNode merged = ((ConfigResult.Loaded<JsonNode>) result).value();
        assertThat(merged.get("alpha").asInt()).isEqualTo(1);
        assertThat(merged.get("beta").asInt()).isEqualTo(99);
        assertThat(merged.get("gamma").asInt()).isEqualTo(3);
    }

    @Test
    void readWithDefaultsSafeReturnsDefaultsOnAbsent() {
        defaultsRegistry.register("defaults.absent",
                () -> {
                    ObjectNode d = objectMapper.createObjectNode();
                    d.put("x", 42);
                    return d;
                });

        ConfigResult<JsonNode> result =
                configService.readWithDefaultsSafe("defaults.absent");
        assertThat(result).isInstanceOf(ConfigResult.Loaded.class);
        assertThat(((ConfigResult.Loaded<JsonNode>) result).value()
                .get("x").asInt()).isEqualTo(42);
    }

    @Test
    void readWithDefaultsSafePreservesUnavailable() {
        defaultsRegistry.register("defaults.unavailable",
                () -> {
                    ObjectNode d = objectMapper.createObjectNode();
                    d.put("safe", true);
                    return d;
                });

        TenantContext.clear();

        ConfigResult<JsonNode> result =
                configService.readWithDefaultsSafe("defaults.unavailable");

        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
    }

    // ---- diagnostics ----

    @Test
    void unavailableReasonDoesNotContainRawExceptionMessage() {
        TenantContext.clear();
        ConfigResult<JsonNode> result = configService.readSafe("any.key");
        assertThat(result).isInstanceOf(ConfigResult.Unavailable.class);
        String reason = ((ConfigResult.Unavailable<JsonNode>) result).reason();
        // Reason should be a sanitized classification, not raw exception text
        assertThat(reason).doesNotContain("Exception")
                .doesNotContain("at ")
                .doesNotContain("java.");
    }

    @Autowired
    private AdminConfigValidationRegistry validationRegistry;

    @Test
    void transactionRollbackOnValidationFailurePreventsPartialPersistence() {
        ObjectNode seed = objectMapper.createObjectNode();
        seed.put("existing", true);
        configService.write("rollback.guard", seed, "admin");
        assertThat(configService.read("rollback.guard")).isPresent();

        validationRegistry.register("rollback.target",
                (key, value) -> value.has("reject")
                        ? java.util.Optional.of("rejected by policy")
                        : java.util.Optional.empty());

        ObjectNode rejected = objectMapper.createObjectNode();
        rejected.put("reject", true);
        assertThatThrownBy(() ->
                configService.write("rollback.target", rejected, "admin"))
                .isInstanceOf(ConfigValidationException.class);

        assertThat(configService.read("rollback.target")).isEmpty();
        assertThat(configService.read("rollback.guard")).isPresent();
        assertThat(configService.read("rollback.guard").get()
                .get("existing").asBoolean()).isTrue();
    }

    @Test
    void memoryConfigResolverFailsClosedWhenTransactionalReadFails() {
        // Force the Spring @Transactional proxy to throw BEFORE entering
        // readSafe's method body. This reproduces a real infrastructure
        // failure (e.g. connection pool exhaustion) where
        // PlatformTransactionManager.getTransaction() fails.
        // The TransactionException escapes the proxy and is caught by
        // MemoryModuleConfigResolver.resolve()'s outer catch block.
        doThrow(new CannotCreateTransactionException(
                "simulated connection pool exhaustion"))
                .when(transactionManager).getTransaction(any());
        try {
            MemoryModuleConfig config = memoryConfigResolver.resolve();

            assertThat(config.enabled()).isFalse();
            assertThat(config.autoInjectionEnabled()).isFalse();
            assertThat(config.toolExposureEnabled()).isFalse();
            assertThat(config.maxFactsPerUser()).isEqualTo(0);
        } finally {
            // Reset spy before @AfterEach so configRepository.deleteAll() works
            Mockito.reset(transactionManager);
        }
    }

    private ObjectNode keepSentinel() {
        ObjectNode s = objectMapper.createObjectNode();
        s.put("$secret", "keep");
        return s;
    }
}
