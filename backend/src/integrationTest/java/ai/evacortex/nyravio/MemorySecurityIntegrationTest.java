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
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.MemoryOperationResult;
import ai.evacortex.nyravio.memory.StoreFactCommand;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * Security integration test for memory endpoints: verifies that the real
 * JWT authentication pipeline protects /api/memory/* from unauthenticated
 * and invalid-token access, and that authenticated access returns owned data.
 */
class MemorySecurityIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private PersonalMemoryService memoryService;
    @Autowired private UserFactRepository factRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    private MockMvc mockMvc;

    private static final String PASSWORD = "SecurePass123!";

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .get("/").header("X-Requested-With", "Nyravio"))
                .build();
    }

    @Test
    void memoryEndpointsEnforceAuthentication() throws Exception {
        // Single-tenant mode: login resolves to "test-tenant" regardless
        // of X-Tenant-Id header. Create the tenant if it doesn't exist
        // and register the user under that tenant.
        String tenantId = "test-tenant";
        transactionTemplate.executeWithoutResult(status -> {
            if (tenantRepository.findById(tenantId).isEmpty()) {
                tenantRepository.save(new Tenant(tenantId, "Test tenant"));
            }
        });

        String email = "sectest-" + UUID.randomUUID().toString().substring(0, 6)
                + "@example.com";
        User user = transactionTemplate.execute(status -> {
            User u = new User(tenantId, email, "SecurityTest",
                    passwordService.hash(PASSWORD), Role.USER);
            userRepository.save(u);
            return u;
        });
        String userId = user.getId();

        // Store a fact via service (bypassing controller).
        MemoryOperationResult stored = memoryService.storeFact(
                new StoreFactCommand.UserDirect(
                        tenantId, userId, "Security test preference", "general", null));
        assertThat(stored).isInstanceOf(MemoryOperationResult.Stored.class);
        String factId = ((MemoryOperationResult.Stored) stored).fact().getId();
        long factVersion = ((MemoryOperationResult.Stored) stored).fact().getVersion();

        // 1. Authenticated GET /api/memory/facts returns owned fact.
        String accessToken = loginAndGetAccessToken(email);
        MvcResult authResult = mockMvc.perform(get("/api/memory/facts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        String authBody = authResult.getResponse().getContentAsString();
        assertThat(authBody).contains(factId);

        // 2. GET /api/memory/facts without token → 401.
        mockMvc.perform(get("/api/memory/facts"))
                .andExpect(status().isUnauthorized());

        // 3. DELETE /api/memory/facts/{factId} with invalid token → 401.
        MvcResult deleteResult = mockMvc.perform(
                        delete("/api/memory/facts/{factId}", factId)
                                .param("expectedVersion", String.valueOf(factVersion))
                                .header(HttpHeaders.AUTHORIZATION,
                                        "Bearer invalid-token-value"))
                .andExpect(status().isUnauthorized())
                .andReturn();

        // 4. Response must not disclose personal memory content.
        String deleteBody = deleteResult.getResponse().getContentAsString();
        assertThat(deleteBody)
                .as("Rejected response must not contain fact content")
                .doesNotContain("Security test preference");

        // 5. Persisted fact state unchanged after rejected requests.
        UserFact persistedFact = factRepository.findById(factId).orElseThrow();
        assertThat(persistedFact.isForgotten())
                .as("Fact must not be forgotten after rejected delete").isFalse();
        assertThat(persistedFact.getContent())
                .as("Fact content must be unchanged").isEqualTo("Security test preference");
    }

    private String loginAndGetAccessToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email
                                + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString()).get("accessToken").asString();
    }
}
