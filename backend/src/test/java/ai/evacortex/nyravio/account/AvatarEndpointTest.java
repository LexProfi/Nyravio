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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
import ai.evacortex.nyravio.upload.FileUploadResponse;
import ai.evacortex.nyravio.upload.FileUploadService;
import java.time.Instant;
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
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class AvatarEndpointTest {

    private static final String USER_ID = "user-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock private UserRepository userRepository;
    @Mock private PasswordService passwordService;
    @Mock private AccountLockoutService lockoutService;
    @Mock private AuditService auditService;
    @Mock private FileUploadService fileUploadService;
    @Mock private ai.evacortex.nyravio.preferences.UserPreferencesService preferencesService;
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
    void uploadAvatarReturnsProfileWithAvatarUrl() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        String fileId = UUID.randomUUID().toString();
        when(fileUploadService.uploadFile(any(), eq(TENANT_ID), eq(USER_ID)))
                .thenReturn(new FileUploadResponse(
                        fileId, "avatar.png", 1024, "image/png", "COMPLETED", Instant.now()));

        MockMultipartFile file = new MockMultipartFile(
                "file", "avatar.png", "image/png", new byte[1024]);

        ResponseEntity<?> response = controller.uploadAvatar(file, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        ProfileResponse body = (ProfileResponse) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.avatarUrl()).isEqualTo("/api/files/" + fileId + "/content");
    }

    @Test
    void uploadAvatarRejectsOversizedFile() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        byte[] largeContent = new byte[3 * 1024 * 1024];
        MockMultipartFile file = new MockMultipartFile(
                "file", "big.png", "image/png", largeContent);

        ResponseEntity<?> response = controller.uploadAvatar(file, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(fileUploadService, never()).uploadFile(any(), any(), any());
    }

    @Test
    void uploadAvatarRejectsNonImageType() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        MockMultipartFile file = new MockMultipartFile(
                "file", "doc.pdf", "application/pdf", new byte[100]);

        ResponseEntity<?> response = controller.uploadAvatar(file, authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(fileUploadService, never()).uploadFile(any(), any(), any());
    }

    @Test
    void uploadAvatarUnauthenticatedReturns401() {
        ResponseEntity<?> response = controller.uploadAvatar(
                new MockMultipartFile("file", "a.png", "image/png", new byte[1]),
                unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void deleteAvatarClearsAvatarUrl() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        user.setAvatarFileId("old-file-id");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<ProfileResponse> response =
                controller.deleteAvatar(authenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().avatarUrl()).isNull();
        assertThat(user.getAvatarFileId()).isNull();
    }

    @Test
    void deleteAvatarUnauthenticatedReturns401() {
        ResponseEntity<ProfileResponse> response =
                controller.deleteAvatar(unauthenticatedRequest());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void profileResponseIncludesAvatarUrl() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        user.setAvatarFileId("file-123");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<ProfileResponse> response =
                controller.getProfile(authenticatedRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().avatarUrl()).isEqualTo("/api/files/file-123/content");
    }

    @Test
    void profileResponseNullAvatarWhenNoFile() {
        User user = new User(TENANT_ID, "test@example.com", "Test", "hash", Role.USER);
        setUserId(user, USER_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

        ResponseEntity<ProfileResponse> response =
                controller.getProfile(authenticatedRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().avatarUrl()).isNull();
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
