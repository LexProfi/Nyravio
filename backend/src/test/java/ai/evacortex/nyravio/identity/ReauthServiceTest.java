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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReauthServiceTest {

    @Mock private MfaService mfaService;
    @Mock private AuditService auditService;

    private ReauthService reauthService;

    @BeforeEach
    void setUp() {
        reauthService = new ReauthService(mfaService, auditService);
    }

    @Test
    void verifyReauthSucceedsWithValidTotp() {
        User user = createMfaUser();
        when(mfaService.verifyTotp(user, "123456")).thenReturn(true);

        assertThatCode(() -> reauthService.verifyReauth(
                user, "test-tenant", "123456", null, "127.0.0.1"))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyReauthSucceedsWithValidRecoveryCode() {
        User user = createMfaUser();
        when(mfaService.verifyRecoveryCode(user, "abcde-fghij")).thenReturn(true);

        assertThatCode(() -> reauthService.verifyReauth(
                user, "test-tenant", null, "abcde-fghij", "127.0.0.1"))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyReauthFailsWithInvalidTotp() {
        User user = createMfaUser();
        when(mfaService.verifyTotp(user, "000000")).thenReturn(false);

        assertThatThrownBy(() -> reauthService.verifyReauth(
                user, "test-tenant", "000000", null, "127.0.0.1"))
                .isInstanceOf(ReauthRequiredException.class);
    }

    @Test
    void verifyReauthFailsWithInvalidRecovery() {
        User user = createMfaUser();
        when(mfaService.verifyRecoveryCode(user, "invalid-code")).thenReturn(false);

        assertThatThrownBy(() -> reauthService.verifyReauth(
                user, "test-tenant", null, "invalid-code", "127.0.0.1"))
                .isInstanceOf(ReauthRequiredException.class);
    }

    @Test
    void verifyReauthFailsWithNoCredentials() {
        User user = createMfaUser();

        assertThatThrownBy(() -> reauthService.verifyReauth(
                user, "test-tenant", null, null, "127.0.0.1"))
                .isInstanceOf(ReauthRequiredException.class);
    }

    @Test
    void verifyReauthSkipsWhenMfaNotEnabled() {
        User user = new User("test-tenant", "test@example.com", "Test", "hash", Role.USER);

        assertThatCode(() -> reauthService.verifyReauth(
                user, "test-tenant", null, null, "127.0.0.1"))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyReauthAuditsFailure() {
        User user = createMfaUser();
        when(mfaService.verifyTotp(user, "000000")).thenReturn(false);

        assertThatThrownBy(() -> reauthService.verifyReauth(
                user, "test-tenant", "000000", null, "127.0.0.1"))
                .isInstanceOf(ReauthRequiredException.class);

        verify(auditService).record(any(AuditEntry.class));
    }

    @Test
    void verifyReauthDoesNotAuditSuccess() {
        User user = createMfaUser();
        when(mfaService.verifyTotp(user, "123456")).thenReturn(true);

        reauthService.verifyReauth(user, "test-tenant", "123456", null, "127.0.0.1");

        verify(auditService, never()).record(any(AuditEntry.class));
    }

    private User createMfaUser() {
        User user = new User("test-tenant", "test@example.com", "Test", "hash", Role.USER);
        user.setMfaEnabled(true);
        return user;
    }
}
