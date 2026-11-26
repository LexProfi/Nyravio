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

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class SsoOnlyModeIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AdminConfigRepository adminConfigRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "sso-only@example.com", "SSO User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        adminConfigRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void loginBlockedWhenSsoOnlyEnabled() throws Exception {
        AdminConfigEntry entry = new AdminConfigEntry("test-tenant",
                "identity.federation.sso-only");
        entry.setConfigValue("true");
        adminConfigRepository.save(entry);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"sso-only@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.ssoEndpoint").value("/api/auth/sso/providers"));
    }

    @Test
    void loginAllowedWhenSsoOnlyDisabled() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"sso-only@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void loginAllowedAfterSsoOnlyRemoved() throws Exception {
        AdminConfigEntry entry = new AdminConfigEntry("test-tenant",
                "identity.federation.sso-only");
        entry.setConfigValue("true");
        adminConfigRepository.save(entry);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"sso-only@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isForbidden());

        adminConfigRepository.deleteAll();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"sso-only@example.com\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk());
    }
}
