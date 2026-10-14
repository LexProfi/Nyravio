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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
class MfaLoginIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TotpService totpService;
    @Autowired private MfaService mfaService;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User mfaUser;
    private String base32Secret;
    private List<String> recoveryCodes;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        // Create user with MFA enabled
        mfaUser = new User("test-tenant", "mfalogin@example.com", "MFA Login",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(mfaUser);

        base32Secret = totpService.generateSecret();
        String encrypted = totpService.encrypt(base32Secret);
        mfaUser.setTotpSecret(encrypted);
        mfaUser.setMfaEnabled(true);
        userRepository.save(mfaUser);

        recoveryCodes = mfaService.regenerateRecoveryCodes(mfaUser);

        // Also create a user without MFA for comparison
        User noMfaUser = new User("test-tenant", "nomfa@example.com", "No MFA",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(noMfaUser);
    }

    @AfterEach
    void tearDown() {
        recoveryCodeRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginWithMfaReturnsChallengeInsteadOfTokens() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.mfaPendingToken").isNotEmpty())
                .andExpect(jsonPath("$.pendingTokenExpiresIn").isNumber())
                .andReturn();

        // Should NOT contain access/refresh tokens
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.has("accessToken")).isFalse();
        assertThat(body.has("refreshToken")).isFalse();
    }

    @Test
    void loginWithoutMfaReturnsTokensDirectly() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nomfa@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());
    }

    @Test
    void mfaVerifyWithValidTotpReturnsFullTokens() throws Exception {
        // Step 1: Login to get pending token
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        // Step 2: Verify with valid TOTP
        String validCode = generateTotpCode(base32Secret);

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + validCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.userId").value(mfaUser.getId()))
                .andExpect(jsonPath("$.displayName").value("MFA Login"));
    }

    @Test
    void mfaVerifyWithInvalidTotpReturnsUnauthorized() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"000000\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void mfaVerifyWithRecoveryCodeReturnsFullTokens() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        // Use first recovery code
        String code = recoveryCodes.getFirst();

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"recoveryCode\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void recoveryCodeCanOnlyBeUsedOnce() throws Exception {
        String code = recoveryCodes.getFirst();

        // First use: login + verify with recovery code
        MvcResult login1 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body1 = objectMapper.readTree(login1.getResponse().getContentAsString());
        String token1 = body1.get("mfaPendingToken").stringValue();

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + token1
                                + "\",\"recoveryCode\":\"" + code + "\"}"))
                .andExpect(status().isOk());

        // Second use with same code: should fail
        MvcResult login2 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body2 = objectMapper.readTree(login2.getResponse().getContentAsString());
        String token2 = body2.get("mfaPendingToken").stringValue();

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + token2
                                + "\",\"recoveryCode\":\"" + code + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void mfaVerifyWithInvalidPendingTokenReturnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"invalid-token\",\"totpCode\":\"123456\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void mfaVerifyWithAccessTokenRejectsWrongTokenType() throws Exception {
        // Login as non-MFA user to get a real ACCESS token
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nomfa@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginBody.get("accessToken").stringValue();

        // Try to use ACCESS token as PENDING_MFA — should be rejected
        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + accessToken
                                + "\",\"totpCode\":\"123456\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingMfaTokenCannotBeUsedAsAccessToken() throws Exception {
        // Login MFA user to get pending token
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        // Try to use pending token to access authenticated endpoint
        mockMvc.perform(post("/api/mfa/enroll")
                        .header("Authorization", "Bearer " + pendingToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void failedMfaAttemptsIncrementLockoutCounter() throws Exception {
        // Login to get pending token
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        // Fail MFA verification
        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"000000\"}"))
                .andExpect(status().isUnauthorized());

        User updated = userRepository.findById(mfaUser.getId()).orElseThrow();
        assertThat(updated.getFailedLoginAttempts()).isEqualTo(1);
    }

    private String generateTotpCode(String base32Secret) {
        byte[] secretBytes = TotpService.base32Decode(base32Secret);
        long timeStep = java.time.Instant.now().getEpochSecond() / 30;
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
