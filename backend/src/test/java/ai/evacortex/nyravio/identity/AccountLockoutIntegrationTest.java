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

import java.time.Instant;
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
class AccountLockoutIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        User user = new User("test-tenant", "lockout@example.com", "Lockout Test",
                passwordService.hash("correctPassword123"), Role.USER);
        userRepository.save(user);

        User admin = new User("test-tenant", "admin@example.com", "Admin",
                passwordService.hash("adminPassword123"), Role.ADMIN);
        userRepository.save(admin);
    }

    @AfterEach
    void tearDown() {
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void accountLockedAfterFiveFailedAttempts() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"lockout@example.com","password":"wrong"}
                                    """))
                    .andExpect(status().isUnauthorized());
        }

        // 6th attempt with correct password should still fail (locked)
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lockout@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isUnauthorized());

        User user = userRepository.findByTenantIdAndEmail("test-tenant", "lockout@example.com")
                .orElseThrow();
        assertThat(user.getLockedUntil()).isNotNull();
        assertThat(user.getLockedUntil()).isAfter(Instant.now());
    }

    @Test
    void lockedAccountReturnsSameErrorAsWrongPassword() throws Exception {
        // Wrong password response
        MvcResult wrongPwResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lockout@example.com","password":"wrong"}
                                """))
                .andExpect(status().isUnauthorized())
                .andReturn();

        // Lock the account
        User user = userRepository.findByTenantIdAndEmail("test-tenant", "lockout@example.com")
                .orElseThrow();
        user.setLockedUntil(Instant.now().plusSeconds(900));
        user.setLockoutLevel(1);
        userRepository.save(user);

        // Locked account response
        MvcResult lockedResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lockout@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isUnauthorized())
                .andReturn();

        // Responses must be identical (no info leak)
        assertThat(wrongPwResult.getResponse().getStatus())
                .isEqualTo(lockedResult.getResponse().getStatus());
        assertThat(wrongPwResult.getResponse().getContentAsString())
                .isEqualTo(lockedResult.getResponse().getContentAsString());
    }

    @Test
    void successfulLoginResetsCounterAndEscalation() throws Exception {
        // Fail 3 times
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"lockout@example.com","password":"wrong"}
                                    """))
                    .andExpect(status().isUnauthorized());
        }

        // Successful login
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lockout@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk());

        User user = userRepository.findByTenantIdAndEmail("test-tenant", "lockout@example.com")
                .orElseThrow();
        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockoutLevel()).isZero();
        assertThat(user.getLockedUntil()).isNull();
    }

    @Test
    void adminUnlockResetsLockout() throws Exception {
        // Lock the account
        User user = userRepository.findByTenantIdAndEmail("test-tenant", "lockout@example.com")
                .orElseThrow();
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(Instant.now().plusSeconds(900));
        user.setLockoutLevel(2);
        userRepository.save(user);

        // Get admin token
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"adminPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode adminBody = objectMapper.readTree(adminLogin.getResponse().getContentAsString());
        String adminToken = adminBody.get("accessToken").stringValue();

        // Admin unlock
        mockMvc.perform(post("/api/admin/users/" + user.getId() + "/unlock")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        User updated = userRepository.findById(user.getId()).orElseThrow();
        assertThat(updated.getFailedLoginAttempts()).isZero();
        assertThat(updated.getLockedUntil()).isNull();
        assertThat(updated.getLockoutLevel()).isZero();

        // User can now log in
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lockout@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void adminUnlockRequiresAdminRole() throws Exception {
        User regularUser = new User("test-tenant", "regular@example.com", "Regular",
                passwordService.hash("regularPass123"), Role.USER);
        userRepository.save(regularUser);

        // Get regular user token
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"regular@example.com","password":"regularPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(login.getResponse().getContentAsString());
        String token = body.get("accessToken").stringValue();

        User lockedUser = userRepository.findByTenantIdAndEmail("test-tenant", "lockout@example.com")
                .orElseThrow();

        mockMvc.perform(post("/api/admin/users/" + lockedUser.getId() + "/unlock")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCannotUnlockNonexistentUser() throws Exception {
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"adminPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode adminBody = objectMapper.readTree(adminLogin.getResponse().getContentAsString());
        String adminToken = adminBody.get("accessToken").stringValue();

        mockMvc.perform(post("/api/admin/users/nonexistent-id/unlock")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }
}
