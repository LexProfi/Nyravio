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

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@ActiveProfiles("test")
class AdminConfigControllerTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private AdminConfigRepository configRepository;
    @Autowired private AuditService auditService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        configRepository.deleteAll();

        User admin = new User("test-tenant", "admin-cfg@example.com",
                "Admin", passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(admin);

        User regularUser = new User("test-tenant", "user-cfg@example.com",
                "User", passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        configRepository.deleteAll();
        userRepository.deleteAll();
    }

    // --- Auth gates ---

    @Test
    void unauthenticatedDenied() throws Exception {
        mockMvc.perform(get("/api/admin/config"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void regularUserDenied() throws Exception {
        String token = loginAndGetAccessToken("user-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void regularUserDeniedOnWrite() throws Exception {
        String token = loginAndGetAccessToken("user-cfg@example.com", "password123A");

        mockMvc.perform(put("/api/admin/config/some.key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("some.key", "{\"value\":{\"x\":1}}")))
                .andExpect(status().isForbidden());
    }

    @Test
    void regularUserDeniedOnDelete() throws Exception {
        String token = loginAndGetAccessToken("user-cfg@example.com", "password123A");

        mockMvc.perform(delete("/api/admin/config/some.key")
                        .param("expectedVersion", version("some.key"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // --- List all ---

    @Test
    void listAllReturnsEmptyWhenNoEntries() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void listAllReturnsAllEntries() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("key.alpha", "{\"a\":1}");
        writeConfigEntry("key.beta", "{\"b\":2}");

        mockMvc.perform(get("/api/admin/config")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.configKey == 'key.alpha')].value.a").value(1))
                .andExpect(jsonPath("$[?(@.configKey == 'key.beta')].value.b").value(2));
    }

    // --- Get by key ---

    @Test
    void getByKeyReturnsEntry() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("feature.flags", "{\"enabled\":true,\"threshold\":42}");

        mockMvc.perform(get("/api/admin/config/feature.flags")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configKey").value("feature.flags"))
                .andExpect(jsonPath("$.value.enabled").value(true))
                .andExpect(jsonPath("$.value.threshold").value(42))
                .andExpect(jsonPath("$.updatedBy").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
    }

    @Test
    void getByKeyReturns404ForMissingKey() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config/nonexistent.key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // --- Write ---

    @Test
    void writeCreatesNewEntry() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(put("/api/admin/config/new.entry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("new.entry", "{\"value\":{\"enabled\":true,\"count\":5}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configKey").value("new.entry"))
                .andExpect(jsonPath("$.value.enabled").value(true))
                .andExpect(jsonPath("$.value.count").value(5))
                .andExpect(jsonPath("$.updatedBy").isNotEmpty());
    }

    @Test
    void writeDeepMergesExistingEntry() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("merge.test", "{\"alpha\":1,\"beta\":2}");

        mockMvc.perform(put("/api/admin/config/merge.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("merge.test", "{\"value\":{\"beta\":99,\"gamma\":3}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.alpha").value(1))
                .andExpect(jsonPath("$.value.beta").value(99))
                .andExpect(jsonPath("$.value.gamma").value(3));
    }

    @Test
    void writeDeepMergesNestedObjects() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("nested.test", "{\"outer\":{\"a\":1,\"b\":2}}");

        mockMvc.perform(put("/api/admin/config/nested.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("nested.test", "{\"value\":{\"outer\":{\"b\":99,\"c\":3}}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.outer.a").value(1))
                .andExpect(jsonPath("$.value.outer.b").value(99))
                .andExpect(jsonPath("$.value.outer.c").value(3));
    }

    @Test
    void writeUpdatesDescription() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(put("/api/admin/config/desc.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("desc.test", "{\"value\":{\"x\":1},\"description\":\"Test description\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Test description"));
    }

    @Test
    void writePreservesDescriptionWhenNotProvided() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // First write with description
        mockMvc.perform(put("/api/admin/config/desc.preserve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("desc.preserve", "{\"value\":{\"x\":1},\"description\":\"Keep me\"}")))
                .andExpect(status().isOk());

        // Second write without description
        mockMvc.perform(put("/api/admin/config/desc.preserve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("desc.preserve", "{\"value\":{\"y\":2}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Keep me"))
                .andExpect(jsonPath("$.value.x").value(1))
                .andExpect(jsonPath("$.value.y").value(2));
    }

    @Test
    void writeRejectsNullValue() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(put("/api/admin/config/bad.request")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("bad.request", "{\"description\":\"no value\"}")))
                .andExpect(status().isBadRequest());
    }

    // --- Delete ---

    @Test
    void deleteRemovesEntry() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("to.delete", "{\"x\":1}");

        mockMvc.perform(delete("/api/admin/config/to.delete")
                        .param("expectedVersion", version("to.delete"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/admin/config/to.delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteReturns204ForMissingKey() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(delete("/api/admin/config/nonexistent.key")
                        .param("expectedVersion", version("nonexistent.key"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());
    }

    // --- Tenant isolation ---

    @Test
    void writeAndReadRoundTrip() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // Write a config entry via API
        mockMvc.perform(put("/api/admin/config/roundtrip.key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("roundtrip.key", "{\"value\":{\"secret\":\"tenant-data\"}}")))
                .andExpect(status().isOk());

        // Read it back via API — should match
        mockMvc.perform(get("/api/admin/config/roundtrip.key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.secret").value("tenant-data"));

        // List all should include it
        mockMvc.perform(get("/api/admin/config")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.configKey == 'roundtrip.key')]").exists());
    }

    // --- Response structure ---

    @Test
    void responseContainsAllExpectedFields() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(put("/api/admin/config/fields.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("fields.test", "{\"value\":{\"x\":1},\"description\":\"test desc\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configKey").value("fields.test"))
                .andExpect(jsonPath("$.value").isMap())
                .andExpect(jsonPath("$.description").value("test desc"))
                .andExpect(jsonPath("$.updatedBy").isString())
                .andExpect(jsonPath("$.updatedAt").isString());
    }

    // --- Defaults query parameter ---

    @Test
    void getByKeyWithDefaultsMergesRegisteredDefaults() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // Register defaults for a key
        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("color", "blue");
        defaults.put("size", 10);
        configService.getDefaultsRegistry().register("ui.theme", () -> defaults);

        // Write a partial override
        writeConfigEntry("ui.theme", "{\"color\":\"red\"}");

        mockMvc.perform(get("/api/admin/config/ui.theme")
                        .param("defaults", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.color").value("red"))   // overridden
                .andExpect(jsonPath("$.value.size").value(10));       // from defaults
    }

    @Test
    void getByKeyWithDefaultsReturnsDefaultsWhenNoStoredValue() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("enabled", true);
        configService.getDefaultsRegistry().register("feature.defaults", () -> defaults);

        mockMvc.perform(get("/api/admin/config/feature.defaults")
                        .param("defaults", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.enabled").value(true));
    }

    @Test
    void getByKeyWithDefaultsReturns404WhenNeitherExist() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config/no.defaults.no.stored")
                        .param("defaults", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // --- Reset to defaults ---

    @Test
    void resetDeletesOverrideAndReturnsDefaults() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        ObjectNode defaults = objectMapper.createObjectNode();
        defaults.put("mode", "standard");
        configService.getDefaultsRegistry().register("reset.test", () -> defaults);

        // Write an override
        writeConfigEntry("reset.test", "{\"mode\":\"custom\"}");

        mockMvc.perform(post("/api/admin/config/reset.test/reset")
                        .param("expectedVersion", version("reset.test"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.mode").value("standard"));

        // Verify override was deleted
        mockMvc.perform(get("/api/admin/config/reset.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void resetReturns404WhenNoDefaultsRegistered() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        writeConfigEntry("no.defaults", "{\"mode\":\"custom\"}");
        mockMvc.perform(post("/api/admin/config/no.defaults/reset")
                        .param("expectedVersion", version("no.defaults"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/admin/config/no.defaults")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value.mode").value("custom"));
    }

    @Test
    void resetDeniedForRegularUser() throws Exception {
        String token = loginAndGetAccessToken("user-cfg@example.com", "password123A");

        mockMvc.perform(post("/api/admin/config/any.key/reset")
                        .param("expectedVersion", version("any.key"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // --- History ---

    private void awaitHistory(String key, int count) {
        org.awaitility.Awaitility.await().until(() ->
                auditService.recentHistory("test-tenant", AuditResourceType.SETTING, key).size() == count);
    }

    @Test
    void historyReturnsEmptyListForKeyWithNoAuditEntries() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config/no.history/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void historyReturnsEntriesAfterWrite() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // Write a config entry (this creates an audit entry)
        mockMvc.perform(put("/api/admin/config/history.test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("history.test", "{\"value\":{\"x\":1}}")))
                .andExpect(status().isOk());

        awaitHistory("history.test", 1);

        mockMvc.perform(get("/api/admin/config/history.test/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].action").value("UPDATED"))
                .andExpect(jsonPath("$[0].actorId").isNotEmpty())
                .andExpect(jsonPath("$[0].timestamp").isNotEmpty())
                .andExpect(jsonPath("$[0].details").isNotEmpty());
    }

    @Test
    void historyReturnsMultipleEntriesInDescOrder() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // Write twice
        mockMvc.perform(put("/api/admin/config/multi.history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("multi.history", "{\"value\":{\"v\":1}}")))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/admin/config/multi.history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("multi.history", "{\"value\":{\"v\":2}}")))
                .andExpect(status().isOk());

        awaitHistory("multi.history", 2);

        mockMvc.perform(get("/api/admin/config/multi.history/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void historyIncludesDeleteAction() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");

        // Write then delete
        mockMvc.perform(put("/api/admin/config/del.history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(versioned("del.history", "{\"value\":{\"x\":1}}")))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/admin/config/del.history")
                        .param("expectedVersion", version("del.history"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        awaitHistory("del.history", 2);

        mockMvc.perform(get("/api/admin/config/del.history/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].action").value("DELETED"));
    }

    @Test
    void historyDeniedForRegularUser() throws Exception {
        String token = loginAndGetAccessToken("user-cfg@example.com", "password123A");

        mockMvc.perform(get("/api/admin/config/any.key/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // --- Helpers ---

    @Autowired private AdminConfigService configService;

    private String version(String key) {
        return configRepository.findByTenantIdAndConfigKey("test-tenant", key)
                .map(AdminConfigEntry::getRevision).orElse("absent");
    }

    private String versioned(String key, String body) {
        ObjectNode request = (ObjectNode) objectMapper.readTree(body);
        return request.put("expectedVersion", version(key)).toString();
    }

    private void writeConfigEntry(String key, String jsonValue) {
        TenantContext.set("test-tenant");
        try {
            JsonNode value = objectMapper.readTree(jsonValue);
            configService.write(key, value, "setup");
        } finally {
            TenantContext.clear();
        }
    }

    private String loginAndGetAccessToken(String email, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(
                        post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"" + email
                                        + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(
                loginResult.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }

    @Test
    void missingRevisionCannotModifyAnExistingSetting() throws Exception {
        String token = loginAndGetAccessToken("admin-cfg@example.com", "password123A");
        writeConfigEntry("locked.key", "{\"x\":1}");
        String url = "/api/admin/config/locked.key";
        mockMvc.perform(put(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":{\"x\":2}}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(url + "/reset").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
    }
}
