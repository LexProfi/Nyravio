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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
class ApiKeyIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TotpService totpService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "test@example.com", "Test User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        recoveryCodeRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void generateApiKeyReturnsKey() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").doesNotExist());
    }

    @Test
    void generateApiKeyRequiresAuth() throws Exception {
        mockMvc.perform(post("/api/user/api-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void revokeApiKeySucceeds() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void apiKeyCanAuthenticateRequests() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        MvcResult genResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode genBody = objectMapper.readTree(genResult.getResponse().getContentAsString());
        String apiKey = genBody.get("apiKey").stringValue();

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", apiKey))
                .andExpect(status().isOk());
    }

    @Test
    void revokedApiKeyCannotAuthenticate() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        MvcResult genResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode genBody = objectMapper.readTree(genResult.getResponse().getContentAsString());
        String apiKey = genBody.get("apiKey").stringValue();

        mockMvc.perform(delete("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", apiKey))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredApiKeyCannotAuthenticate() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        Instant pastExpiry = Instant.now().minus(1, ChronoUnit.HOURS);

        MvcResult genResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expiresAt\":\"" + pastExpiry.toString() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode genBody = objectMapper.readTree(genResult.getResponse().getContentAsString());
        String apiKey = genBody.get("apiKey").stringValue();

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", apiKey))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void apiKeyAndBearerTokenBothWork() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        MvcResult genResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode genBody = objectMapper.readTree(genResult.getResponse().getContentAsString());
        String apiKey = genBody.get("apiKey").stringValue();

        mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", apiKey))
                .andExpect(status().isOk());
    }

    @Test
    void generateApiKeyWithMfaRequiresReauth() throws Exception {
        User mfaUser = createMfaUser("mfa@example.com", "password123A");
        String accessToken = loginMfaUserAndGetAccessToken(mfaUser, "mfa@example.com", "password123A");

        mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void generateApiKeyWithMfaAndValidTotp() throws Exception {
        User mfaUser = createMfaUser("mfa2@example.com", "password123A");
        String base32Secret = totpService.decrypt(mfaUser.getTotpSecret());
        String accessToken = loginMfaUserAndGetAccessToken(mfaUser, "mfa2@example.com", "password123A");

        String totpCode = generateTotpCode(base32Secret, 1);

        mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"totpCode\":\"" + totpCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKey").isNotEmpty());
    }

    @Test
    void generateApiKeyReplacesExisting() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        MvcResult firstResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode firstBody = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        String firstKey = firstBody.get("apiKey").stringValue();

        MvcResult secondResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode secondBody = objectMapper.readTree(secondResult.getResponse().getContentAsString());
        String secondKey = secondBody.get("apiKey").stringValue();

        assertThat(secondKey).isNotEqualTo(firstKey);

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", firstKey))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", secondKey))
                .andExpect(status().isOk());
    }

    @Test
    void disabledUserApiKeyRejected() throws Exception {
        String accessToken = loginAndGetAccessToken("test@example.com", "password123A");

        MvcResult genResult = mockMvc.perform(post("/api/user/api-key")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode genBody = objectMapper.readTree(genResult.getResponse().getContentAsString());
        String apiKey = genBody.get("apiKey").stringValue();

        User user = userRepository.findByTenantIdAndEmail("test-tenant", "test@example.com")
                .orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        mockMvc.perform(get("/api/user/sessions")
                        .header("X-Api-Key", apiKey))
                .andExpect(status().isUnauthorized());
    }

    private String loginAndGetAccessToken(String email, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        return loginBody.get("accessToken").stringValue();
    }

    private User createMfaUser(String email, String password) {
        User user = new User("test-tenant", email, "MFA User",
                passwordService.hash(password), Role.USER);
        userRepository.save(user);

        String base32Secret = totpService.generateSecret();
        String encrypted = totpService.encrypt(base32Secret);
        user.setTotpSecret(encrypted);
        user.setMfaEnabled(true);
        userRepository.save(user);
        return user;
    }

    private String loginMfaUserAndGetAccessToken(User mfaUser, String email, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();
        String base32Secret = totpService.decrypt(mfaUser.getTotpSecret());
        String totpCode = generateTotpCode(base32Secret);

        MvcResult mfaResult = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + totpCode + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode mfaBody = objectMapper.readTree(mfaResult.getResponse().getContentAsString());
        return mfaBody.get("accessToken").stringValue();
    }

    private String generateTotpCode(String base32Secret) {
        return generateTotpCode(base32Secret, 0);
    }

    private String generateTotpCode(String base32Secret, int stepOffset) {
        byte[] secretBytes = TotpService.base32Decode(base32Secret);
        long timeStep = java.time.Instant.now().getEpochSecond() / 30 + stepOffset;
        byte[] timeBytes = java.nio.ByteBuffer.allocate(8).putLong(timeStep).array();
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
            mac.init(new javax.crypto.spec.SecretKeySpec(secretBytes, "HmacSHA1"));
            byte[] hash = mac.doFinal(timeBytes);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
