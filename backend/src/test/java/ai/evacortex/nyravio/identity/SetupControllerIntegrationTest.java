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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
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
class SetupControllerIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AdminConfigRepository adminConfigRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();
    }

    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
        adminConfigRepository.findByTenantIdAndConfigKey("test-tenant", "setup.completed")
                .ifPresent(adminConfigRepository::delete);
    }

    @Test
    void setupCreatesFirstAdmin() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.displayName").value("Admin"))
                .andExpect(jsonPath("$.role").value("SYSTEM_ADMIN"))
                .andReturn();

        // Refresh token is now in an HttpOnly cookie, not in the response body
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("refreshToken");

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();
        assertThat(rtCookie.isHttpOnly()).isTrue();

        assertThat(userRepository.countByTenantId("test-tenant")).isEqualTo(1);
    }

    @Test
    void setupRejectsWhenUserAlreadyExists() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin2@example.com","displayName":"Admin 2","password":"securePass456"}
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void setupValidatesPasswordLength() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"short"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void setupValidatesEmailFormat() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"not-an-email","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void setupWritesCompletedFlag() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated());

        var flag = adminConfigRepository.findByTenantIdAndConfigKey("test-tenant", "setup.completed");
        assertThat(flag).isPresent();
        assertThat(flag.get().getConfigValue()).contains("completedAt");
        assertThat(flag.get().getUpdatedBy()).isEqualTo("setup-wizard");
    }

    @Test
    void setupRejectsWhenFlagExists() throws Exception {
        AdminConfigEntry flag = new AdminConfigEntry("test-tenant", "setup.completed");
        flag.setConfigValue("{\"completedAt\":\"2026-01-01T00:00:00Z\"}");
        flag.setUpdatedBy("setup-wizard");
        flag.setUpdatedAt(Instant.now());
        adminConfigRepository.save(flag);

        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isConflict());

        assertThat(userRepository.countByTenantId("test-tenant")).isZero();
    }

    @Test
    void setupRejectsFromNonAllowedNetwork() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(request -> {
                            request.setRemoteAddr("10.0.0.5");
                            return request;
                        })
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith(
                        "Setup wizard access is restricted to trusted network addresses.")));

        assertThat(userRepository.countByTenantId("test-tenant")).isZero();
    }

    @Test
    void setupAllowsFromLoopback() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.1");
                            return request;
                        })
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated());

        assertThat(userRepository.countByTenantId("test-tenant")).isEqualTo(1);
    }

    @Test
    void setupCreatesSessionAndRefreshSucceeds() throws Exception {
        MvcResult setupResult = mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie rtCookie = setupResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getValue()).isNotEmpty();

        // Refresh should succeed because setup now creates a session record
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void setupResponseIncludesCsrfToken() throws Exception {
        mockMvc.perform(post("/api/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","displayName":"Admin","password":"securePass123"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.csrfToken").isNotEmpty());
    }
}
