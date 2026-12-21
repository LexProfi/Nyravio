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
package ai.evacortex.nyravio.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.AccountLockoutService;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SecurityEpochCacheService;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.preferences.UserPreferencesService;
import ai.evacortex.nyravio.upload.FileUploadService;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class AccountDataEndpointTest {

    private static final String USER_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock private UserRepository userRepository;
    @Mock private PasswordService passwordService;
    @Mock private AccountLockoutService lockoutService;
    @Mock private AuditService auditService;
    @Mock private FileUploadService fileUploadService;
    @Mock private UserPreferencesService preferencesService;
    @Mock private SessionService sessionService;
    @Mock private SecurityEpochCacheService epochCache;

    private ProfileController controller;

    @BeforeEach
    void setUp() {
        controller = new ProfileController(
                new ProfileService(userRepository, fileUploadService, preferencesService, auditService),
                new AccountSecurityService(userRepository, passwordService, lockoutService,
                        auditService, sessionService, epochCache));
    }

    @Test
    void dataExportReturnsUserData() {
        User user = createUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(preferencesService.getPreferences(TENANT_ID, USER_ID)).thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.exportData(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body).containsKey("exportedAt");
        assertThat(body.get("version")).isEqualTo(1);
        assertThat(body).containsKey("profile");
    }

    @Test
    void dataExportIncludesProfileFields() {
        User user = createUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(preferencesService.getPreferences(TENANT_ID, USER_ID)).thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.exportData(authenticatedRequest());

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        @SuppressWarnings("unchecked")
        Map<String, Object> profile = (Map<String, Object>) body.get("profile");
        assertThat(profile.get("email")).isEqualTo("test@example.com");
        assertThat(profile.get("displayName")).isEqualTo("Test User");
        assertThat(profile.get("role")).isEqualTo("USER");
    }

    @Test
    void dataExportUnauthenticatedReturns401() {
        ResponseEntity<?> response = controller.exportData(unauthenticatedRequest());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void deleteAccountDisablesUser() {
        User user = createUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(passwordService.verify("correct-password", user.getPasswordHash()))
                .thenReturn(true);

        ResponseEntity<?> response = controller.deleteAccount(
                new DeleteAccountRequest("correct-password"), authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(user.isEnabled()).isFalse();

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertThat(body.get("message")).isEqualTo("Account scheduled for deletion");
        assertThat(body.get("gracePeriodDays")).isEqualTo(30);
    }

    @Test
    void deleteAccountRejectsWrongPassword() {
        User user = createUser();
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
        when(passwordService.verify("wrong-password", user.getPasswordHash()))
                .thenReturn(false);

        ResponseEntity<?> response = controller.deleteAccount(
                new DeleteAccountRequest("wrong-password"), authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(user.isEnabled()).isTrue();
    }

    @Test
    void deleteAccountUnauthenticatedReturns401() {
        ResponseEntity<?> response = controller.deleteAccount(
                new DeleteAccountRequest("any"), unauthenticatedRequest());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private User createUser() {
        User user = new User(TENANT_ID, "test@example.com", "Test User", "hash", Role.USER);
        setUserId(user, USER_ID);
        return user;
    }

    private MockHttpServletRequest authenticatedRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(
                USER_ID, TENANT_ID, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(),
                Instant.now().plusSeconds(3600)));
        return request;
    }

    private MockHttpServletRequest unauthenticatedRequest() {
        return new MockHttpServletRequest();
    }

    private static void setUserId(User user, String id) {
        try {
            var field = User.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(user, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
