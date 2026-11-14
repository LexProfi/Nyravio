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

import ai.evacortex.nyravio.audit.AuditService;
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

import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiKeyStatusEndpointTest {

    private static final String USER_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock private ApiKeyService apiKeyService;
    @Mock private ReauthService reauthService;
    @Mock private UserRepository userRepository;
    @Mock private AuditService auditService;

    private ApiKeyController controller;

    @BeforeEach
    void setUp() {
        controller = new ApiKeyController(apiKeyService, reauthService, userRepository, auditService);
    }

    @Test
    void returnsNoKeyWhenUserHasNoApiKey() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<Map<String, Object>> response =
                controller.getApiKeyStatus(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("hasKey")).isEqualTo(false);
        assertThat(response.getBody().get("expired")).isEqualTo(false);
    }

    @Test
    void returnsActiveKeyStatus() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        user.setApiKeyHash("some-hash");
        user.setApiKeyExpiresAt(Instant.now().plusSeconds(86400));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<Map<String, Object>> response =
                controller.getApiKeyStatus(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("hasKey")).isEqualTo(true);
        assertThat(response.getBody().get("expired")).isEqualTo(false);
    }

    @Test
    void returnsExpiredKeyStatus() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        user.setApiKeyHash("some-hash");
        user.setApiKeyExpiresAt(Instant.now().minusSeconds(86400));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<Map<String, Object>> response =
                controller.getApiKeyStatus(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("hasKey")).isEqualTo(true);
        assertThat(response.getBody().get("expired")).isEqualTo(true);
    }

    @Test
    void unauthenticatedReturns401() {
        ResponseEntity<Map<String, Object>> response =
                controller.getApiKeyStatus(unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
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
