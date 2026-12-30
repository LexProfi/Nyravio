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
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ToolTrustServiceTest {

    private final ToolTrustPreferenceRepository repository =
            mock(ToolTrustPreferenceRepository.class);
    private final PersonalToolServerConfigService configService =
            mock(PersonalToolServerConfigService.class);

    private ToolTrustService service;

    @BeforeEach
    void setUp() {
        service = new ToolTrustService(repository, configService);
        when(configService.isEnabled()).thenReturn(true);
        when(configService.isTrustLevelsEnabled()).thenReturn(true);
    }

    @Test
    void defaultTrustIsAsk() {
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                any(), any(), any()))
                .thenReturn(Optional.empty());

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ASK);
    }

    @Test
    void alwaysTrustReturnsAlways() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.ALWAYS);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ALWAYS);
    }

    @Test
    void legacyPreferenceAloneRequiresApproval() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.SESSION);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ASK);
    }

    @Test
    void sessionTrustAfterGrantReturnsAlways() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.SESSION);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        service.grantSessionTrust("conv1",
                "personal::Gmail::send");

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ALWAYS);
    }

    @Test
    void sessionTrustDoesNotLeakAcrossConversations() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.SESSION);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        service.grantSessionTrust("conv1",
                "personal::Gmail::send");

        TrustLevel conv2 = service.getEffectiveTrust(
                "t1", "u1", "conv2", "personal::Gmail::send");

        assertThat(conv2).isEqualTo(TrustLevel.ASK);
    }

    @Test
    void trustLevelsDisabledReturnsAsk() {
        when(configService.isTrustLevelsEnabled())
                .thenReturn(false);

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ASK);
    }

    @Test
    void clearSessionRemovesAllToolsForConversation() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.SESSION);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        service.grantSessionTrust("conv1",
                "personal::Gmail::send");
        service.clearSession("conv1");

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", "conv1", "personal::Gmail::send");

        assertThat(result).isEqualTo(TrustLevel.ASK);
    }

    @Test
    void grantPersistentTrustCreatesNew() {
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.empty());

        service.grantPersistentTrust(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.ALWAYS);

        verify(repository).save(any(ToolTrustPreference.class));
    }

    @Test
    void grantPersistentTrustUpdatesExisting() {
        ToolTrustPreference pref = new ToolTrustPreference(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.ASK);
        when(repository.findByTenantIdAndUserIdAndQualifiedToolName(
                "t1", "u1", "personal::Gmail::send"))
                .thenReturn(Optional.of(pref));

        service.grantPersistentTrust(
                "t1", "u1", "personal::Gmail::send",
                TrustLevel.ALWAYS);

        assertThat(pref.getTrustLevel())
                .isEqualTo(TrustLevel.ALWAYS);
        verify(repository).save(pref);
    }

    @Test
    void revokeAllDeletesAll() {
        service.revokeAll("t1", "u1");
        verify(repository)
                .deleteAllByTenantIdAndUserId("t1", "u1");
    }

    @Test
    void sessionTrustNullConversationIdIsNoop() {
        service.grantSessionTrust(null,
                "personal::Gmail::send");

        TrustLevel result = service.getEffectiveTrust(
                "t1", "u1", null, "personal::Gmail::send");

        assertThat(result).isIn(TrustLevel.ASK, TrustLevel.SESSION);
    }
}
