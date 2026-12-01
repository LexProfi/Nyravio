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

import jakarta.servlet.http.Cookie;
import java.nio.ByteBuffer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
class TrustedDeviceIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TotpService totpService;
    @Autowired private TrustedDeviceRepository trustedDeviceRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User mfaUser;
    private String base32Secret;
    private User noMfaUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        mfaUser = new User("test-tenant", "mfa@example.com", "MFA User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(mfaUser);

        base32Secret = totpService.generateSecret();
        mfaUser.setTotpSecret(totpService.encrypt(base32Secret));
        mfaUser.setMfaEnabled(true);
        userRepository.save(mfaUser);

        noMfaUser = new User("test-tenant", "nomfa@example.com", "No MFA User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(noMfaUser);
    }

    @AfterEach
    void tearDown() {
        trustedDeviceRepository.deleteAll();
        sessionRepository.deleteAll();
        recoveryCodeRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginWithMfaAndTrustDeviceReturnsTrustedDeviceToken() throws Exception {
        String pendingToken = loginAndGetPendingToken();
        String totpCode = generateTotpCode(base32Secret);

        MvcResult mfaResult = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + totpCode
                                + "\",\"trustDevice\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        // Trusted device token is now in an HttpOnly cookie
        Cookie tdtCookie = mfaResult.getResponse().getCookie("nyravio_tdt");
        assertThat(tdtCookie).isNotNull();
        assertThat(tdtCookie.getValue()).isNotBlank();
        assertThat(tdtCookie.isHttpOnly()).isTrue();
    }

    @Test
    void loginWithValidTrustedDeviceTokenSkipsMfa() throws Exception {
        Cookie tdtCookie = trustDeviceAndGetCookie();

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(tdtCookie)
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.mfaRequired").doesNotExist())
                .andReturn();

        // Refresh token is now in an HttpOnly cookie
        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    @Test
    void loginWithInvalidTrustedDeviceTokenRequiresMfa() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("nyravio_tdt", "garbage-invalid-token"))
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.mfaPendingToken").isNotEmpty());
    }

    @Test
    void listTrustedDevicesReturnsDevices() throws Exception {
        Cookie tdtCookie = trustDeviceAndGetCookie();

        String accessToken = loginWithTrustedDevice(tdtCookie);

        MvcResult listResult = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode devices = objectMapper.readTree(listResult.getResponse().getContentAsString());
        assertThat(devices.size()).isEqualTo(1);
    }

    @Test
    void revokeTrustedDevice() throws Exception {
        Cookie tdtCookie = trustDeviceAndGetCookie();
        String accessToken = loginWithTrustedDevice(tdtCookie);

        MvcResult listResult = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode devices = objectMapper.readTree(listResult.getResponse().getContentAsString());
        String deviceId = devices.get(0).get("id").stringValue();

        mockMvc.perform(delete("/api/user/trusted-devices/" + deviceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        MvcResult afterResult = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode afterDevices = objectMapper.readTree(afterResult.getResponse().getContentAsString());
        assertThat(afterDevices.size()).isEqualTo(0);
    }

    @Test
    void revokeAllTrustedDevices() throws Exception {
        trustDeviceAndGetCookie();

        String pendingToken2 = loginAndGetPendingToken();
        String totpCode2 = generateTotpCode(base32Secret, 1);
        MvcResult mfaResult2 = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken2
                                + "\",\"totpCode\":\"" + totpCode2
                                + "\",\"trustDevice\":true}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body2 = objectMapper.readTree(mfaResult2.getResponse().getContentAsString());
        String accessToken = body2.get("accessToken").stringValue();

        MvcResult listBefore = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode beforeDevices = objectMapper.readTree(listBefore.getResponse().getContentAsString());
        assertThat(beforeDevices.size()).isEqualTo(2);

        mockMvc.perform(delete("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        MvcResult listAfter = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode afterDevices = objectMapper.readTree(listAfter.getResponse().getContentAsString());
        assertThat(afterDevices.size()).isEqualTo(0);
    }

    @Test
    void revokedTrustedDeviceCannotSkipMfa() throws Exception {
        Cookie tdtCookie = trustDeviceAndGetCookie();
        String accessToken = loginWithTrustedDevice(tdtCookie);

        MvcResult listResult = mockMvc.perform(get("/api/user/trusted-devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode devices = objectMapper.readTree(listResult.getResponse().getContentAsString());
        String deviceId = devices.get(0).get("id").stringValue();

        mockMvc.perform(delete("/api/user/trusted-devices/" + deviceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(tdtCookie)
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.mfaPendingToken").isNotEmpty());
    }

    @Test
    void trustedDeviceTokenNotReturnedWhenNotRequested() throws Exception {
        String pendingToken = loginAndGetPendingToken();
        String totpCode = generateTotpCode(base32Secret);

        MvcResult mfaResult = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + totpCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        // No trusted device cookie should be set when trustDevice is not requested
        Cookie tdtCookie = mfaResult.getResponse().getCookie("nyravio_tdt");
        assertThat(tdtCookie == null || tdtCookie.getValue() == null || tdtCookie.getValue().isEmpty()).isTrue();
    }

    @Test
    void listDevicesRequiresAuth() throws Exception {
        mockMvc.perform(get("/api/user/trusted-devices"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginWithoutMfaDoesNotUseTrustedDevice() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(new Cookie("nyravio_tdt", "some-token-value"))
                        .content("{\"email\":\"nomfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.mfaRequired").doesNotExist())
                .andReturn();

        // Refresh token is now in an HttpOnly cookie
        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    private String loginAndGetPendingToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        return loginBody.get("mfaPendingToken").stringValue();
    }

    private Cookie trustDeviceAndGetCookie() throws Exception {
        String pendingToken = loginAndGetPendingToken();
        String totpCode = generateTotpCode(base32Secret);

        MvcResult mfaResult = mockMvc.perform(post("/api/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaPendingToken\":\"" + pendingToken
                                + "\",\"totpCode\":\"" + totpCode
                                + "\",\"trustDevice\":true}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie tdtCookie = mfaResult.getResponse().getCookie("nyravio_tdt");
        assertThat(tdtCookie).isNotNull();
        return tdtCookie;
    }

    private String loginWithTrustedDevice(Cookie tdtCookie) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(tdtCookie)
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }

    private String generateTotpCode(String base32Secret) {
        return generateTotpCode(base32Secret, 0);
    }

    private String generateTotpCode(String base32Secret, int stepOffset) {
        byte[] secretBytes = TotpService.base32Decode(base32Secret);
        long timeStep = java.time.Instant.now().getEpochSecond() / 30 + stepOffset;
        byte[] timeBytes = ByteBuffer.allocate(8).putLong(timeStep).array();
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA1"));
            byte[] hash = mac.doFinal(timeBytes);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            return String.format("%06d", binary % 1_000_000);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
