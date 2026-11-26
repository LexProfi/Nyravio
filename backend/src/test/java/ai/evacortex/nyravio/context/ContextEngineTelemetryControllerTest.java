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
package ai.evacortex.nyravio.context;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@ActiveProfiles("test")
class ContextEngineTelemetryControllerTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TelemetryRingBuffer telemetryBuffer;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        telemetryBuffer.clear();

        User admin = new User("test-tenant", "admin-ce@example.com",
                "Admin", passwordService.hash("password123A"),
                Role.SYSTEM_ADMIN);
        userRepository.save(admin);

        User regularUser = new User("test-tenant",
                "user-ce@example.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void adminCanAccessTelemetry() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").exists())
                .andExpect(jsonPath("$.records").isArray());
    }

    @Test
    void regularUserDenied() throws Exception {
        String token = loginAndGetAccessToken(
                "user-ce@example.com", "password123A");

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticatedDenied() throws Exception {
        mockMvc.perform(
                get("/api/admin/context-engine/telemetry"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void groupByModelReturnsGroupedResult() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .param("group-by-model", "true")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupedByModel").exists())
                .andExpect(jsonPath("$.enabled").exists());
    }

    @Test
    void customLimitApplied() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        addSampleTelemetryRecords(5);

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .param("limit", "2")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(2));
    }

    @Test
    void emptyBufferReturnsEmptyRecords() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records.length()").value(0));
    }

    @Test
    void defaultLimitIsUsed() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        addSampleTelemetryRecords(25);

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.records.length()").value(20));
    }

    @Test
    void enabledFieldReflectsConfiguration() throws Exception {
        String token = loginAndGetAccessToken(
                "admin-ce@example.com", "password123A");

        mockMvc.perform(get("/api/admin/context-engine/telemetry")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
    }

    private void addSampleTelemetryRecords(int count) {
        for (int i = 0; i < count; i++) {
            telemetryBuffer.add(new AssemblyTelemetryRecord(
                    "corr-" + i, null, "model-" + (i % 3),
                    1000, 200, 800, 0.5,
                    PressureMode.NORMAL, 1,
                    System.currentTimeMillis(),
                    List.of()));
        }
    }

    private String loginAndGetAccessToken(
            String email, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(
                post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email
                                + "\",\"password\":\""
                                + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(
                loginResult.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }
}
