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

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import jakarta.servlet.http.Cookie;
import java.nio.ByteBuffer;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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


@SpringBootTest
@ActiveProfiles("test")
class MfaPolicyIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TotpService totpService;
    @Autowired private AdminConfigRepository adminConfigRepository;
    @Autowired private TrustedDeviceRepository trustedDeviceRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    private MockMvc mockMvc;
    private User noMfaUser;
    private User mfaUser;
    private String base32Secret;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        noMfaUser = new User("test-tenant", "nomfa@example.com", "No MFA User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(noMfaUser);

        mfaUser = new User("test-tenant", "mfa@example.com", "MFA User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(mfaUser);

        base32Secret = totpService.generateSecret();
        mfaUser.setTotpSecret(totpService.encrypt(base32Secret));
        mfaUser.setMfaEnabled(true);
        userRepository.save(mfaUser);
    }

    @AfterEach
    void tearDown() {
        adminConfigRepository.deleteAll();
        trustedDeviceRepository.deleteAll();
        sessionRepository.deleteAll();
        recoveryCodeRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginWithoutMfaWhenPolicyNotSetSucceeds() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nomfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    @Test
    void loginWithoutMfaWhenPolicyRequiredThrows403() throws Exception {
        setMfaPolicy("true");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nomfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginWithMfaEnabledIgnoresPolicy() throws Exception {
        setMfaPolicy("true");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"mfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.mfaPendingToken").isNotEmpty());
    }

    @Test
    void loginWithPolicyDisabledSucceeds() throws Exception {
        setMfaPolicy("false");

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nomfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    @Test
    void loginWithPolicySetToNonBooleanSucceeds() throws Exception {
        setMfaPolicy("something");

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nomfa@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    private void setMfaPolicy(String value) {
        AdminConfigEntry entry = new AdminConfigEntry("test-tenant", "identity.mfa.required");
        entry.setConfigValue(value);
        entry.setUpdatedAt(Instant.now());
        adminConfigRepository.save(entry);
    }
}
