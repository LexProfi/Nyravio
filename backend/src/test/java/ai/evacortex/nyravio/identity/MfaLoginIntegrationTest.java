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

import jakarta.servlet.http.Cookie;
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
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        mfaUser = new User("test-tenant", "mfalogin@example.com", "MFA Login",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(mfaUser);

        base32Secret = totpService.generateSecret();
        String encrypted = totpService.encrypt(base32Secret);
        mfaUser.setTotpSecret(encrypted);
        mfaUser.setMfaEnabled(true);
        userRepository.save(mfaUser);

        recoveryCodes = mfaService.regenerateRecoveryCodes(mfaUser);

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

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.has("accessToken")).isFalse();
        assertThat(body.has("refreshToken")).isFalse();
    }

    @Test
    void loginWithoutMfaReturnsTokensDirectly() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nomfa@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        // Refresh token is now in an HttpOnly cookie
        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    @Test
    void mfaVerifyWithValidTotpReturnsFullTokens() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();
        String validCode = generateTotpCode(base32Secret);

        MvcResult mfaResult = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + validCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.userId").value(mfaUser.getId()))
                .andExpect(jsonPath("$.displayName").value("MFA Login"))
                .andReturn();

        // Refresh token is now in an HttpOnly cookie
        Cookie rtCookie = mfaResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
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
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nomfa@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginBody.get("accessToken").stringValue();

        mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + accessToken
                                + "\",\"totpCode\":\"123456\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingMfaTokenCannotBeUsedAsAccessToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfalogin@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String pendingToken = loginBody.get("mfaPendingToken").stringValue();

        mockMvc.perform(post("/api/mfa/enroll")
                        .header("Authorization", "Bearer " + pendingToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void failedMfaAttemptsIncrementLockoutCounter() throws Exception {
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
