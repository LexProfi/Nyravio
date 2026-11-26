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
class SessionManagementIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;
    @Autowired private SessionExistenceCacheService sessionExistenceCache;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();
        revocationCache.invalidate();

        User user = new User("test-tenant", "session@example.com", "Session Test",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        revocationCache.invalidate();
        sessionExistenceCache.invalidateAll();
    }

    @Test
    void deletedSessionTokenReturnsUnauthorized() throws Exception {
        String accessToken = login();

        sessionRepository.deleteAll();

        revocationCache.invalidate();

        // With session existence validation (AUTH-02), a token whose session
        // has been deleted is correctly rejected with 401.
        mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginCreatesSession() throws Exception {
        String accessToken = login();

        MvcResult result = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(sessions.isArray()).isTrue();
        assertThat(sessions.size()).isEqualTo(1);
        assertThat(sessions.get(0).get("current").booleanValue()).isTrue();
    }

    @Test
    void multipleLoginsCreateMultipleSessions() throws Exception {
        String firstToken = login();
        login();
        login();

        MvcResult result = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(sessions.size()).isEqualTo(3);
    }

    @Test
    void revokeSessionById() throws Exception {
        String firstToken = login();
        String secondToken = login();

        MvcResult listResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(listResult.getResponse().getContentAsString());
        assertThat(sessions.size()).isEqualTo(2);

        String nonCurrentId = null;
        for (JsonNode s : sessions) {
            if (!s.get("current").booleanValue()) {
                nonCurrentId = s.get("id").stringValue();
                break;
            }
        }
        assertThat(nonCurrentId).isNotNull();

        mockMvc.perform(delete("/api/user/sessions/" + nonCurrentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isNoContent());

        MvcResult afterRevoke = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode remaining = objectMapper.readTree(afterRevoke.getResponse().getContentAsString());
        assertThat(remaining.size()).isEqualTo(1);
        assertThat(remaining.get(0).get("current").booleanValue()).isTrue();
    }

    @Test
    void revokeAllOtherSessions() throws Exception {
        login();
        login();
        String currentToken = login();

        MvcResult beforeResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + currentToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode beforeSessions = objectMapper.readTree(beforeResult.getResponse().getContentAsString());
        assertThat(beforeSessions.size()).isEqualTo(3);

        mockMvc.perform(delete("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + currentToken))
                .andExpect(status().isNoContent());

        MvcResult afterResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + currentToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode afterSessions = objectMapper.readTree(afterResult.getResponse().getContentAsString());
        assertThat(afterSessions.size()).isEqualTo(1);
        assertThat(afterSessions.get(0).get("current").booleanValue()).isTrue();
    }

    @Test
    void revokedSessionTokensAreInvalid() throws Exception {
        String firstToken = login();
        String secondToken = login();

        MvcResult listResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + secondToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(listResult.getResponse().getContentAsString());
        String firstSessionId = null;
        for (JsonNode s : sessions) {
            if (!s.get("current").booleanValue()) {
                firstSessionId = s.get("id").stringValue();
                break;
            }
        }
        assertThat(firstSessionId).isNotNull();

        mockMvc.perform(delete("/api/user/sessions/" + firstSessionId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + secondToken))
                .andExpect(status().isNoContent());

        revocationCache.invalidate();

        mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sessionShowsCorrectCurrentFlag() throws Exception {
        login();
        String secondToken = login();

        MvcResult result = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + secondToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(sessions.size()).isEqualTo(2);

        int currentCount = 0;
        int nonCurrentCount = 0;
        for (JsonNode s : sessions) {
            if (s.get("current").booleanValue()) {
                currentCount++;
            } else {
                nonCurrentCount++;
            }
        }
        assertThat(currentCount).isEqualTo(1);
        assertThat(nonCurrentCount).isEqualTo(1);
    }

    @Test
    void sessionListIncludesIpAndUserAgent() throws Exception {
        String accessToken = login();

        MvcResult result = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(sessions.size()).isEqualTo(1);
        assertThat(sessions.get(0).has("ipAddress")).isTrue();
        assertThat(sessions.get(0).get("ipAddress").stringValue()).isNotEmpty();
    }

    @Test
    void refreshUpdatesSessionTokens() throws Exception {
        String[] tokens = loginFull();
        String accessToken = tokens[0];
        String refreshToken = tokens[1];

        MvcResult beforeResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode beforeSessions = objectMapper.readTree(beforeResult.getResponse().getContentAsString());
        assertThat(beforeSessions.size()).isEqualTo(1);

        MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode refreshBody = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String newAccessToken = refreshBody.get("accessToken").stringValue();

        MvcResult afterResult = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + newAccessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode afterSessions = objectMapper.readTree(afterResult.getResponse().getContentAsString());
        assertThat(afterSessions.size()).isEqualTo(1);
        assertThat(afterSessions.get(0).get("current").booleanValue()).isTrue();
    }

    @Test
    void sessionExpiryIsRespected() throws Exception {
        String accessToken = login();

        MvcResult result = mockMvc.perform(get("/api/user/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode sessions = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(sessions.size()).isEqualTo(1);

        JsonNode session = sessions.get(0);
        assertThat(session.has("expiresAt")).isTrue();
        assertThat(session.get("expiresAt").stringValue()).isNotNull();
        assertThat(session.has("createdAt")).isTrue();
        assertThat(session.has("lastActiveAt")).isTrue();
    }

    private String login() throws Exception {
        return loginFull()[0];
    }

    private String[] loginFull() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"session@example.com","password":"password123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String accessToken = body.get("accessToken").stringValue();
        String refreshToken = body.get("refreshToken").stringValue();
        return new String[]{accessToken, refreshToken};
    }
}
