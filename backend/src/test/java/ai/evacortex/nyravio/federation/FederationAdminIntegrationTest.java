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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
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
class FederationAdminIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private FederationProviderRepository providerRepository;
    @Autowired private SsoStateRepository stateRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User admin = new User("test-tenant", "admin@example.com", "Admin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(admin);

        User regularUser = new User("test-tenant", "user@example.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);
    }

    @AfterEach
    void tearDown() {
        stateRepository.deleteAll();
        providerRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void adminCanCreateOidcProvider() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Google\",\"protocol\":\"OIDC\""
                                + ",\"issuerUrl\":\"https://accounts.google.com\""
                                + ",\"clientId\":\"test-client-id\""
                                + ",\"clientSecretRef\":\"plain:test-secret\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.providerName").value("Google"))
                .andExpect(jsonPath("$.protocol").value("OIDC"));
    }

    @Test
    void adminCanListProviders() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Provider1\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Saml-Enabled", "false"))
                .andExpect(jsonPath("$[0].providerName").value("Provider1"));
    }

    @Test
    void adminCanUpdateProvider() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        MvcResult createResult = mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Original\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String providerId = created.get("id").stringValue();

        mockMvc.perform(put("/api/admin/federation/providers/" + providerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Original\",\"protocol\":\"OIDC\""
                                + ",\"issuerUrl\":\"https://updated.example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuerUrl").value("https://updated.example.com"));
    }

    @Test
    void adminCanDeleteProvider() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        MvcResult createResult = mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"ToDelete\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String providerId = created.get("id").stringValue();

        mockMvc.perform(delete("/api/admin/federation/providers/" + providerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        assertThat(providerRepository.findById(providerId)).isEmpty();
    }

    @Test
    void regularUserCannotAccessAdminEndpoints() throws Exception {
        String token = loginAndGetAccessToken("user@example.com", "password123A");

        mockMvc.perform(get("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void renameToExistingNameOnUpdateRejected() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"First\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated());

        MvcResult secondResult = mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Second\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode second = objectMapper.readTree(secondResult.getResponse().getContentAsString());
        String secondId = second.get("id").stringValue();

        mockMvc.perform(put("/api/admin/federation/providers/" + secondId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"First\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void duplicateProviderNameRejected() throws Exception {
        String token = loginAndGetAccessToken("admin@example.com", "password123A");

        mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Duplicate\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/federation/providers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerName\":\"Duplicate\",\"protocol\":\"OIDC\"}"))
                .andExpect(status().isConflict());
    }

    private String loginAndGetAccessToken(String email, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }
}
