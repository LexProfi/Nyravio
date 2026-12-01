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
class RefreshTokenRotationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "rotation@example.com", "Rotation Test",
                passwordService.hash("rotationPass123"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void refreshRevokesOldRefreshToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"rotation@example.com","password":"rotationPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie originalRtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(originalRtCookie).isNotNull();

        MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(originalRtCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie newRtCookie = refreshResult.getResponse().getCookie("nyravio_rt");
        assertThat(newRtCookie).isNotNull();
        assertThat(newRtCookie.getValue()).isNotEqualTo(originalRtCookie.getValue());

        // Old refresh token must be rejected
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(originalRtCookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshReturnsNewValidTokenPair() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"rotation@example.com","password":"rotationPass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.displayName").value("Rotation Test"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andReturn();

        Cookie newRtCookie = refreshResult.getResponse().getCookie("nyravio_rt");
        assertThat(newRtCookie).isNotNull();
        assertThat(newRtCookie.getValue()).isNotEmpty();

        // New refresh token cookie should also work for another refresh
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(newRtCookie))
                .andExpect(status().isOk());
    }
}
