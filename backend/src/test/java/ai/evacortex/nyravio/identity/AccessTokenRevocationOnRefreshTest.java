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
package ai.evacortex.nyravio.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/**
 * Regression test for P1: JWT access token revocation on refresh.
 *
 * <p>Before the fix, refreshing a token pair only revoked the old refresh token.
 * The old access token (A1) remained valid until natural expiry, allowing a
 * stolen access token to be used even after the legitimate client had rotated
 * to a new pair. The fix revokes both old refresh AND old access JTIs during
 * rotation.
 */
@SpringBootTest
@ActiveProfiles("test")
class AccessTokenRevocationOnRefreshTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();
        revocationCache.invalidate();

        User user = new User("test-tenant", "revchain@example.com", "RevChain Test",
                passwordService.hash("revChainPass123"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        revocationCache.invalidate();
    }

    @Test
    void oldAccessTokenIsRevokedAfterRefresh() throws Exception {
        // Step 1: Login — obtain A1/R1
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"revchain@example.com","password":"revChainPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessTokenA1 = loginBody.get("accessToken").stringValue();
        String refreshTokenR1 = loginBody.get("refreshToken").stringValue();

        // Step 2: Verify A1 works before refresh
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokenA1))
                .andExpect(status().isOk());

        // Step 3: Refresh — rotates to A2/R2, should revoke both R1 and A1
        MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshTokenR1 + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode refreshBody = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String accessTokenA2 = refreshBody.get("accessToken").stringValue();

        assertThat(accessTokenA2).isNotEqualTo(accessTokenA1);

        // Step 4: Old access token A1 must now be REJECTED
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokenA1))
                .andExpect(status().isUnauthorized());

        // Step 5: New access token A2 must work
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokenA2))
                .andExpect(status().isOk());
    }

    @Test
    void oldAccessTokenRevokedAcrossMultipleRefreshes() throws Exception {
        // Login
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"revchain@example.com","password":"revChainPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessA1 = body.get("accessToken").stringValue();
        String refreshR1 = body.get("refreshToken").stringValue();

        // First refresh: R1 → R2, A1 should be revoked
        MvcResult refresh1 = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshR1 + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        body = objectMapper.readTree(refresh1.getResponse().getContentAsString());
        String accessA2 = body.get("accessToken").stringValue();
        String refreshR2 = body.get("refreshToken").stringValue();

        // Second refresh: R2 → R3, A2 should be revoked
        MvcResult refresh2 = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshR2 + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        body = objectMapper.readTree(refresh2.getResponse().getContentAsString());
        String accessA3 = body.get("accessToken").stringValue();

        // All previous access tokens must be rejected
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessA1))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessA2))
                .andExpect(status().isUnauthorized());

        // Only the latest access token works
        mockMvc.perform(get("/api/threads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessA3))
                .andExpect(status().isOk());
    }

    @Test
    void revocationRecordCreatedForOldAccessJti() throws Exception {
        // Login
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"revchain@example.com","password":"revChainPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String refreshToken = body.get("refreshToken").stringValue();

        long revocationsBefore = revocationRepository.count();

        // Refresh
        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk());

        long revocationsAfter = revocationRepository.count();

        // Two revocation records: one for old refresh JTI, one for old access JTI
        assertThat(revocationsAfter - revocationsBefore)
                .describedAs("Both old refresh and old access JTIs must be revoked")
                .isEqualTo(2);
    }
}
