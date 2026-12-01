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
class AuthControllerIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordService passwordService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "alice@example.com", "Alice",
                passwordService.hash("correctPassword123"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
    }

    @Test
    void loginSuccess() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.displayName").value("Alice"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("expiresIn");
        // Refresh token is now in an HttpOnly cookie, not in the response body
        assertThat(body).doesNotContain("refreshToken");

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.isHttpOnly()).isTrue();
        assertThat(rtCookie.getSecure()).isTrue();
        assertThat(rtCookie.getPath()).isEqualTo("/api/auth");
        assertThat(rtCookie.getValue()).isNotEmpty();
    }

    @Test
    void loginWrongPassword() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"wrongPassword"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginNonexistentUser() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"nobody@example.com","password":"anyPassword1"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginDisabledAccount() throws Exception {
        User user = userRepository.findByTenantIdAndEmail("test-tenant", "alice@example.com")
                .orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshSuccess() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        // New refresh token cookie should be set after rotation
        Cookie newRtCookie = refreshResult.getResponse().getCookie("nyravio_rt");
        assertThat(newRtCookie).isNotNull();
        assertThat(newRtCookie.getValue()).isNotEmpty();
    }

    @Test
    void refreshWithInvalidToken() throws Exception {
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("nyravio_rt", "invalid-token")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshWithoutCookie() throws Exception {
        mockMvc.perform(post("/api/auth/refresh"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshAfterAccountDisabled() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        User user = userRepository.findByTenantIdAndEmail("test-tenant", "alice@example.com")
                .orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRejectsAccessToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String body = loginResult.getResponse().getContentAsString();
        // Extract access token from response body
        String accessToken = body.split("\"accessToken\":\"")[1].split("\"")[0];

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("nyravio_rt", accessToken)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginIsCaseInsensitiveForEmail() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"ALICE@EXAMPLE.COM","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Alice"));
    }

    @Test
    void refreshRejectsWithCrossOrigin() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie)
                        .header("Origin", "https://evil.com"))
                .andExpect(status().isForbidden());
    }

    @Test
    void refreshAllowsWithoutOriginHeader() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        // No Origin/Referer header — SameSite=Lax provides protection
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void logoutRejectsWithoutXRequestedWith() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String body = loginResult.getResponse().getContentAsString();
        String accessToken = body.split("\"accessToken\":\"")[1].split("\"")[0];

        // Build a request without the default X-Requested-With header
        MockMvc plainMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        plainMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginResponseIncludesCsrfToken() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.csrfToken").isNotEmpty());
    }

    @Test
    void refreshRejectsOriginWithDifferentPort() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        // Same host but different port — must be rejected
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie)
                        .header("Origin", "https://localhost:9090")
                        .header("Host", "localhost:8080"))
                .andExpect(status().isForbidden());
    }

    @Test
    void cookieBasedLogoutSucceedsWithExpiredAccessToken() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        // Logout without Bearer token — uses cookie-based path.
        // X-Requested-With: Nyravio is set by default in the test MockMvc setup.
        mockMvc.perform(post("/api/auth/logout")
                        .cookie(rtCookie))
                .andExpect(status().isNoContent());

        // Refresh should now fail — session was revoked.
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rtCookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cookieBasedLogoutRejectsWithoutXRequestedWith() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        // Build a request without the default X-Requested-With header
        MockMvc plainMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        // Cookie-based logout without X-Requested-With should be rejected (CSRF)
        plainMvc.perform(post("/api/auth/logout")
                        .cookie(rtCookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void cookieBasedLogoutClearsCookiesEvenWithoutRefreshToken() throws Exception {
        // Logout without any auth — should still succeed and clear cookies
        MvcResult result = mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isNoContent())
                .andReturn();

        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getMaxAge()).isZero();
    }

    @Test
    void cookieBasedLogoutRejectsCrossOrigin() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alice@example.com","password":"correctPassword123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        Cookie rtCookie = loginResult.getResponse().getCookie("nyravio_rt");
        assertThat(rtCookie).isNotNull();

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(rtCookie)
                        .header("Origin", "https://evil.com"))
                .andExpect(status().isForbidden());
    }
}
