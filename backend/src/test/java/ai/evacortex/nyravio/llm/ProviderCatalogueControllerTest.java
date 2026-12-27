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
package ai.evacortex.nyravio.llm;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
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

@SpringBootTest
@ActiveProfiles("test")
class ProviderCatalogueControllerTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private AdminConfigRepository configRepository;
    @Autowired private AdminConfigService config;
    @Autowired private ProviderCatalogueService catalogueService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        // Clear any existing catalogue
        TenantContext.set("test-tenant");
        catalogueService.saveCatalogue(List.of(), "setup");
        config.write(ProviderCatalogueEditor.HIGH_WATER, objectMapper.valueToTree(-1), "setup");
        TenantContext.clear();

        User admin = new User("test-tenant", "admin-llm@example.com",
                "Admin", passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(admin);

        User regularUser = new User("test-tenant", "user-llm@example.com",
                "User", passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        TenantContext.set("test-tenant");
        catalogueService.saveCatalogue(List.of(), "teardown");
        TenantContext.clear();
        userRepository.deleteAll();
    }

    // --- Auth gates ---

    @Test
    void unauthenticatedDenied() throws Exception {
        mockMvc.perform(get("/api/admin/llm-providers"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void regularUserDenied() throws Exception {
        String token = loginAndGetAccessToken("user-llm@example.com", "password123A");

        mockMvc.perform(get("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void regularUserDeniedOnCreate() throws Exception {
        String token = loginAndGetAccessToken("user-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isForbidden());
    }

    @Test
    void cannotConfigurePersonalMcpOauthForLlmProvider() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");
        String body = createConnectionJson().replace(
                "\"authStrategy\": \"BEARER_TOKEN\"",
                "\"authStrategy\": \"MCP_OAUTH\"");
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    // --- List ---

    @Test
    void listAllReturnsEmptyWhenNoCatalogue() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(get("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void listAllReturnsConnections() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create two connections
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson("ANTHROPIC", "https://api.anthropic.com")))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    // --- Create ---

    @Test
    void createAssignsConnectionIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(0))
                .andExpect(jsonPath("$.providerType").value("OPENAI_COMPATIBLE"))
                .andExpect(jsonPath("$.baseUrl").value("https://api.openai.com"))
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void genericConfigurationCannotReplaceOrResetProviderIdentity() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");
        for (String key : List.of("llm.provider.catalogue", ProviderCatalogueEditor.HIGH_WATER)) {
            String path = "/api/admin/config/" + key;
            mockMvc.perform(put(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"value\":0}"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void deletingLastConnectionDoesNotRecycleItsIdentity() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(0));
        mockMvc.perform(delete("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());
        catalogueService.clearCache();

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson("ANTHROPIC", "https://api.anthropic.com")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(1));
    }

    @Test
    void createAutoIncrementsIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(0));

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson("ANTHROPIC", "https://api.anthropic.com")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(1));
    }

    @Test
    void createRedactsCredential() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialHint").value("****key1"));
    }

    // --- Get by index ---

    @Test
    void getByIndexReturnsConnection() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connectionIndex").value(0))
                .andExpect(jsonPath("$.providerType").value("OPENAI_COMPATIBLE"))
                .andExpect(jsonPath("$.credentialHint").value("****key1"));
    }

    @Test
    void getByIndexReturns404ForMissingIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(get("/api/admin/llm-providers/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // --- Update ---

    @Test
    void updateModifiesConnection() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated());

        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.anthropic.com",
                                    "credential": "sk-new-credential",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": false
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.baseUrl").value("https://api.anthropic.com"))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.credentialHint").value("****tial"));
    }

    @Test
    void updatePreservesCredentialWhenNull() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated());

        // Update without credential — should preserve original
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credentialHint").value("****key1"));
    }

    @Test
    void updateReturns404ForMissingIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(put("/api/admin/llm-providers/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isNotFound());
    }

    // --- Delete ---

    @Test
    void deleteRemovesConnection() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated());

        mockMvc.perform(delete("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteReturns404ForMissingIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(delete("/api/admin/llm-providers/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // --- Connection test ---

    @Test
    void testConnectionReturns404ForMissingIndex() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers/999/test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void testConnectionReturnsFailureForUnreachable() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create a connection to an unreachable host
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "LOCAL",
                                    "baseUrl": "http://192.0.2.1:1",
                                    "authStrategy": "NONE",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/llm-providers/0/test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error").isNotEmpty())
                .andExpect(jsonPath("$.responseTimeMs").isNumber());
    }

    // --- Credential redaction edge cases ---

    @Test
    void shortCredentialFullyMasked() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "abc",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialHint").value("****"));
    }

    @Test
    void updateClearsCredentialWithEmptyString() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createConnectionJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialHint").value("****key1"));

        // Update with empty credential — should clear it
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credentialHint").doesNotExist());
    }

    @Test
    void updateReplacesHeadersFully() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create with custom headers
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-Old": "value1", "X-Keep": "value2"}
                                }
                                """))
                .andExpect(status().isCreated());

        // Update with different headers — old ones should NOT be preserved
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-New": "value3"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customHeaders.X-New").exists())
                .andExpect(jsonPath("$.customHeaders.X-Old").doesNotExist())
                .andExpect(jsonPath("$.customHeaders.X-Keep").doesNotExist());
    }

    @Test
    void updateClearsHeadersWithEmptyMap() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create with custom headers
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-Custom": "secret"}
                                }
                                """))
                .andExpect(status().isCreated());

        // Update with empty map — should clear all headers
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customHeaders").isEmpty());
    }

    @Test
    void updatePreservesHeadersWhenNull() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create with custom headers
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-Custom": "secret-value"}
                                }
                                """))
                .andExpect(status().isCreated());

        // Update without customHeaders — should preserve existing
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customHeaders.X-Custom").exists());
    }

    @Test
    void nullCredentialReturnsNullHint() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "LOCAL",
                                    "baseUrl": "http://localhost:11434",
                                    "authStrategy": "NONE",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialHint").doesNotExist());
    }

    // --- Idempotency and round-trip ---

    @Test
    void saveTwiceWithSamePayloadIsIdempotent() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        String body = createConnectionJson();

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionIndex").value(0));

        // Second save via update with identical payload (credential=null to keep)
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "tags": ["production"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connectionIndex").value(0))
                .andExpect(jsonPath("$.providerType").value("OPENAI_COMPATIBLE"))
                .andExpect(jsonPath("$.baseUrl").value("https://api.openai.com"))
                .andExpect(jsonPath("$.credentialHint").value("****key1"))
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void toggleEnabledPreservesCredentialAndHeaders() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create with credential and headers
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-Org": "org-123"}
                                }
                                """))
                .andExpect(status().isCreated());

        // Disable — no credential or headers in payload
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": false
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.credentialHint").value("****key1"))
                .andExpect(jsonPath("$.customHeaders.X-Org").exists());

        // Re-enable
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.credentialHint").value("****key1"))
                .andExpect(jsonPath("$.customHeaders.X-Org").exists());
    }

    @Test
    void headerValuesMaskedInListResponse() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"Authorization": "Bearer secret-token-value"}
                                }
                                """))
                .andExpect(status().isCreated());

        // List should return masked header values, not raw secrets
        MvcResult listResult = mockMvc.perform(get("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].customHeaders.Authorization").exists())
                .andReturn();

        String listBody = listResult.getResponse().getContentAsString();
        JsonNode list = objectMapper.readTree(listBody);
        String headerValue = list.get(0).path("customHeaders").path("Authorization").stringValue();
        // The raw secret must NOT appear in the response
        org.assertj.core.api.Assertions.assertThat(headerValue)
                .isNotEqualTo("Bearer secret-token-value");
    }

    @Test
    void reopenEditRoundTripPreservesAllFields() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");

        // Create
        mockMvc.perform(post("/api/admin/llm-providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "credential": "sk-test-api-key1",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "customHeaders": {"X-Custom": "value1"},
                                    "tags": ["production"]
                                }
                                """))
                .andExpect(status().isCreated());

        // Read (simulating "reopen edit dialog")
        MvcResult readResult = mockMvc.perform(get("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode readJson = objectMapper.readTree(readResult.getResponse().getContentAsString());

        // Verify all expected fields are present
        org.assertj.core.api.Assertions.assertThat(readJson.path("connectionIndex").intValue()).isZero();
        org.assertj.core.api.Assertions.assertThat(readJson.path("providerType").stringValue()).isEqualTo("OPENAI_COMPATIBLE");
        org.assertj.core.api.Assertions.assertThat(readJson.path("baseUrl").stringValue()).isEqualTo("https://api.openai.com");
        org.assertj.core.api.Assertions.assertThat(readJson.path("credentialHint").stringValue()).isEqualTo("****key1");
        org.assertj.core.api.Assertions.assertThat(readJson.path("enabled").booleanValue()).isTrue();
        org.assertj.core.api.Assertions.assertThat(readJson.path("customHeaders").path("X-Custom").isMissingNode()).isFalse();

        // Save again without changes (null credential = keep)
        mockMvc.perform(put("/api/admin/llm-providers/0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "providerType": "OPENAI_COMPATIBLE",
                                    "baseUrl": "https://api.openai.com",
                                    "authStrategy": "BEARER_TOKEN",
                                    "enabled": true,
                                    "tags": ["production"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.credentialHint").value("****key1"))
                .andExpect(jsonPath("$.customHeaders.X-Custom").exists());
    }

    // --- Helpers ---

    private String createConnectionJson() {
        return createConnectionJson("OPENAI_COMPATIBLE", "https://api.openai.com");
    }

    private String createConnectionJson(String providerType, String baseUrl) {
        return """
                {
                    "providerType": "%s",
                    "baseUrl": "%s",
                    "credential": "sk-test-api-key1",
                    "authStrategy": "BEARER_TOKEN",
                    "enabled": true,
                    "tags": ["production"]
                }
                """.formatted(providerType, baseUrl);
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
    void reachableErrorsAndUnrelatedPagesNeverPassValidation() throws Exception {
        String token = loginAndGetAccessToken("admin-llm@example.com", "password123A");
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var code = new java.util.concurrent.atomic.AtomicInteger();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                if (exchange.getRequestMethod().equals("GET")) calls.incrementAndGet();
                byte[] body = "<html>private fixture</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code.get(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            mockMvc.perform(post("/api/admin/llm-providers")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"providerType":"LOCAL","baseUrl":"http://127.0.0.1:%d","authStrategy":"NONE","enabled":true}
                            """.formatted(server.getAddress().getPort()))).andExpect(status().isCreated());
            var falsePositives = new java.util.ArrayList<Integer>();
            for (int status : new int[]{401, 403, 404, 429, 503, 200}) {
                code.set(status);
                String output = mockMvc.perform(post("/api/admin/llm-providers/0/test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                org.junit.jupiter.api.Assertions.assertFalse(output.contains("private fixture"));
                if (objectMapper.readTree(output).path("success").asBoolean()) falsePositives.add(status);
            }
            org.junit.jupiter.api.Assertions.assertEquals(6, calls.get());
            org.junit.jupiter.api.Assertions.assertEquals(List.of(), falsePositives);
        } finally {
            server.stop(0);
        }
    }
}
