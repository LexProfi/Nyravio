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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class PasswordResetIntegrationTest {

    private static final String TENANT = "test-tenant";
    private static final String EMAIL = "reset@example.com";
    private static final String ORIGINAL_PASSWORD = "originalPass123";
    private static final String NEW_PASSWORD = "brandNewPass456";
    private static final String RAW_TOKEN = "test-reset-token-12345678901234567890";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private PasswordResetTokenRepository passwordResetTokenRepository;
    @Autowired private PasswordResetRateLimitRepository rateLimitRepository;
    @Autowired private PasswordHistoryRepository passwordHistoryRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private PasswordResetService resetService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User testUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        testUser = new User(TENANT, EMAIL, "Reset User",
                passwordService.hash(ORIGINAL_PASSWORD), Role.USER);
        userRepository.save(testUser);
    }

    @AfterEach
    void tearDown() {
        passwordResetTokenRepository.deleteAll();
        rateLimitRepository.deleteAll();
        passwordHistoryRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void requestResetReturns200ForKnownUser() throws Exception {
        mockMvc.perform(post("/api/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void requestResetReturns200ForUnknownUser() throws Exception {
        mockMvc.perform(post("/api/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void requestResetSendsNotification() throws Exception {
        mockMvc.perform(post("/api/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\"}"))
                .andExpect(status().isOk());

        assertThat(passwordResetTokenRepository.findAll())
                .anyMatch(t -> t.getUserId().equals(testUser.getId()));
    }

    @Test
    void confirmResetWithValidTokenChangesPassword() throws Exception {
        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void confirmResetWithInvalidTokenReturns200() throws Exception {
        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"completely-invalid-token-value\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void confirmResetWithExpiredTokenReturns200() throws Exception {
        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiredAt = Instant.now().minusSeconds(60);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiredAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + ORIGINAL_PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void confirmResetRevokesAllSessions() throws Exception {
        Session session = new Session(testUser.getId(), TENANT,
                "refresh-jti-1", "access-jti-1", "TestAgent", "127.0.0.1",
                Instant.now().plusSeconds(3600));
        sessionRepository.save(session);

        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        assertThat(sessionRepository.findByUserIdAndExpiresAtAfterOrderByCreatedAtAsc(
                testUser.getId(), Instant.now(),
                org.springframework.data.domain.PageRequest.of(0, 100))).isEmpty();
    }

    @Test
    void confirmResetChecksPasswordHistory() throws Exception {
        passwordHistoryRepository.save(
                new PasswordHistory(testUser.getId(), passwordService.hash(NEW_PASSWORD)));

        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rateLimitPreventsExcessiveRequests() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/password-reset/request")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + EMAIL + "\"}"))
                    .andExpect(status().isOk());
        }

        long tokenCountBefore = passwordResetTokenRepository.findAll().stream()
                .filter(t -> t.getUserId().equals(testUser.getId()))
                .count();

        mockMvc.perform(post("/api/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\"}"))
                .andExpect(status().isOk());

        long tokenCountAfter = passwordResetTokenRepository.findAll().stream()
                .filter(t -> t.getUserId().equals(testUser.getId()))
                .count();

        assertThat(tokenCountAfter).isEqualTo(tokenCountBefore);
    }

    @Test
    void confirmResetTokenCanOnlyBeUsedOnce() throws Exception {
        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        String secondPassword = "anotherStrongP4ss";
        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + secondPassword + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + secondPassword + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void confirmResetEnforcesPasswordPolicy() throws Exception {
        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), TENANT, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void crossTenantTokenRejected() throws Exception {
        String otherTenant = "other-tenant";
        String tokenHash = MfaService.sha256(RAW_TOKEN);
        Instant expiresAt = Instant.now().plusSeconds(900);
        passwordResetTokenRepository.save(
                new PasswordResetToken(testUser.getId(), otherTenant, tokenHash, expiresAt));

        mockMvc.perform(post("/api/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + RAW_TOKEN + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + ORIGINAL_PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }
}
