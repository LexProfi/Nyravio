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
class MfaEnrollmentIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TotpService totpService;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private String accessToken;
    private User user;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        user = new User("test-tenant", "mfa@example.com", "MFA Test",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user);

        // Login to get access token
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"mfa@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(login.getResponse().getContentAsString());
        accessToken = body.get("accessToken").stringValue();
    }

    @AfterEach
    void tearDown() {
        recoveryCodeRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void enrollReturnsSecretAndOtpAuthUri() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/mfa/enroll")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").isNotEmpty())
                .andExpect(jsonPath("$.otpAuthUri").isNotEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String uri = body.get("otpAuthUri").stringValue();
        assertThat(uri).startsWith("otpauth://totp/Nyravio:");
        assertThat(uri).contains("secret=");
    }

    @Test
    void enrollVerifyWithValidCodeEnablesMfa() throws Exception {
        // Start enrollment
        MvcResult enrollResult = mockMvc.perform(post("/api/mfa/enroll")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode enrollBody = objectMapper.readTree(enrollResult.getResponse().getContentAsString());
        String secret = enrollBody.get("secret").stringValue();

        // Generate a valid TOTP code from the secret
        String validCode = generateTotpCode(secret);

        // Verify enrollment
        MvcResult verifyResult = mockMvc.perform(post("/api/mfa/enroll/verify")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"totpCode\":\"" + validCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recoveryCodes").isArray())
                .andReturn();

        JsonNode verifyBody = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
        assertThat(verifyBody.get("recoveryCodes").size()).isEqualTo(8);

        // User should now have MFA enabled
        User updated = userRepository.findById(user.getId()).orElseThrow();
        assertThat(updated.isMfaEnabled()).isTrue();
        assertThat(updated.getTotpSecret()).isNotNull();
    }

    @Test
    void enrollVerifyWithInvalidCodeReturnsUnauthorized() throws Exception {
        // Start enrollment
        mockMvc.perform(post("/api/mfa/enroll")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());

        // Verify with wrong code
        mockMvc.perform(post("/api/mfa/enroll/verify")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"totpCode\":\"000000\"}"))
                .andExpect(status().isUnauthorized());

        // MFA should still be disabled
        User updated = userRepository.findById(user.getId()).orElseThrow();
        assertThat(updated.isMfaEnabled()).isFalse();
    }

    @Test
    void enrollWhenAlreadyEnabledReturnsConflict() throws Exception {
        // Enable MFA directly
        user.setMfaEnabled(true);
        user.setTotpSecret(totpService.encrypt(totpService.generateSecret()));
        userRepository.save(user);

        mockMvc.perform(post("/api/mfa/enroll")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isConflict());
    }

    @Test
    void regenerateRecoveryCodesInvalidatesPreviousCodes() throws Exception {
        // Setup: enroll MFA
        MvcResult enrollResult = mockMvc.perform(post("/api/mfa/enroll")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode enrollBody = objectMapper.readTree(enrollResult.getResponse().getContentAsString());
        String secret = enrollBody.get("secret").stringValue();
        String validCode = generateTotpCode(secret);

        mockMvc.perform(post("/api/mfa/enroll/verify")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"totpCode\":\"" + validCode + "\"}"))
                .andExpect(status().isOk());

        long codesBefore = recoveryCodeRepository.findAllByUserId(user.getId()).size();
        assertThat(codesBefore).isEqualTo(8);

        // Regenerate
        MvcResult regenResult = mockMvc.perform(post("/api/mfa/recovery-codes/regenerate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recoveryCodes").isArray())
                .andReturn();

        JsonNode regenBody = objectMapper.readTree(regenResult.getResponse().getContentAsString());
        assertThat(regenBody.get("recoveryCodes").size()).isEqualTo(8);

        long codesAfter = recoveryCodeRepository.findAllByUserId(user.getId()).size();
        assertThat(codesAfter).isEqualTo(8);
    }

    @Test
    void enrollRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/mfa/enroll"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * Generates a valid TOTP code for testing by using the same HMAC-SHA1 algorithm.
     * This replicates the code generation to produce a known-valid code.
     */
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
