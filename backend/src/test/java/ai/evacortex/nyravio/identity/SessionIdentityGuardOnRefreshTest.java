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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for AUD-R12-01: Session identity guard on refresh.
 *
 * <p>When a client sends the optional {@code X-Expected-Session} header with a
 * refresh request, the server compares it to the session ID embedded in the
 * refresh cookie's JWT. A mismatch means the browser's HttpOnly cookie changed
 * between tabs (another tab logged in), and the refresh must be rejected with
 * 409 Conflict without rotating the token — preventing cross-session rotation.
 *
 * <p>When the header is absent (initialization, legacy clients), the refresh
 * proceeds normally for backward compatibility.
 */
@SpringBootTest
@ActiveProfiles("test")
class SessionIdentityGuardOnRefreshTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;
    @Autowired private SessionExistenceCacheService sessionExistenceCache;
    @Autowired private TokenService tokenService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/").header("X-Requested-With", "Nyravio"))
                .build();
        revocationCache.invalidate();

        User userA = new User("test-tenant", "usera@example.com", "User A",
                passwordService.hash("passwordA123"), Role.USER);
        User userB = new User("test-tenant", "userb@example.com", "User B",
                passwordService.hash("passwordB123"), Role.USER);
        userRepository.save(userA);
        userRepository.save(userB);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        revocationCache.invalidate();
        sessionExistenceCache.invalidateAll();
    }

    // ---- Helper: login and return refresh cookie + session ID ----

    private record LoginResult(Cookie refreshCookie, String sessionId) {}

    private LoginResult loginAndExtract(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = body.get("accessToken").stringValue();
        Cookie rtCookie = result.getResponse().getCookie("nyravio_rt");

        // Extract session ID from the access token's "sid" claim
        TokenClaims claims = tokenService.validate(accessToken);
        return new LoginResult(rtCookie, claims.sessionId());
    }

    // ---- Matching header → 200 ----

    @Test
    void refresh_withMatchingExpectedSession_succeeds() throws Exception {
        LoginResult login = loginAndExtract("usera@example.com", "passwordA123");

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(login.refreshCookie)
                        .header("X-Expected-Session", login.sessionId))
                .andExpect(status().isOk());
    }

    // ---- Mismatched header → 409 (no rotation) ----

    @Test
    void refresh_withMismatchedExpectedSession_returns409() throws Exception {
        // Login as User A — get session A's ID
        LoginResult loginA = loginAndExtract("usera@example.com", "passwordA123");

        // Login as User B — the browser's cookie is now Session B's.
        // This simulates another tab logging in.
        LoginResult loginB = loginAndExtract("userb@example.com", "passwordB123");

        // Attempt refresh with User B's cookie but User A's expected session.
        // This is the cross-tab scenario: Tab A still thinks it's Session A
        // but the shared HttpOnly cookie now belongs to Session B.
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(loginB.refreshCookie)
                        .header("X-Expected-Session", loginA.sessionId))
                .andExpect(status().isConflict());

        // Verify Session B's token was NOT rotated — User B's original
        // refresh cookie must still work for a normal refresh.
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(loginB.refreshCookie))
                .andExpect(status().isOk());
    }

    // ---- No header → 200 (backward compatibility) ----

    @Test
    void refresh_withoutExpectedSessionHeader_succeeds() throws Exception {
        LoginResult login = loginAndExtract("usera@example.com", "passwordA123");

        // No X-Expected-Session header — matches initialization and legacy clients.
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(login.refreshCookie))
                .andExpect(status().isOk());
    }
}
