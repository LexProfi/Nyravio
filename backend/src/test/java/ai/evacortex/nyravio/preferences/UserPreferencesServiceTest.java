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
package ai.evacortex.nyravio.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigResult;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class UserPreferencesServiceTest {

    @Mock private UserPreferencesRepository repository;
    @Mock private AdminConfigService adminConfigService;
    @Mock private AuditService auditService;

    private UserPreferencesService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String TENANT = "t1";
    private static final String USER_ID = "user-1";
    private static final String ADMIN_ID = "admin-1";

    @BeforeEach
    void setUp() {
        UserPreferencesProperties props = new UserPreferencesProperties(2000);
        service = new UserPreferencesService(repository, adminConfigService, auditService, props);
    }

    private UserPreferences makePrefs() {
        return new UserPreferences(TENANT, USER_ID);
    }

    private UserPreferences updatePrefs(String customInstructions, Verbosity verbosity,
                                        Formality formality, CodeStyle codeStyle, String language,
                                        Boolean autoRoutingEnabled, String personalDefaultModelId,
                                        boolean ciProvided, boolean verbosityProvided,
                                        boolean formalityProvided, boolean codeStyleProvided,
                                        boolean languageProvided, boolean autoRoutingProvided,
                                        boolean personalDefaultProvided) {
        return service.updatePreferences(TENANT, USER_ID,
                customInstructions, verbosity, formality, codeStyle, language,
                autoRoutingEnabled, personalDefaultModelId,
                null, null, null, null, null, null, null,
                null, null, null,
                null,
                ciProvided, verbosityProvided, formalityProvided, codeStyleProvided,
                languageProvided, autoRoutingProvided, personalDefaultProvided,
                false, false, false, false, false, false, false,
                false, false, false,
                false);
    }

    @Nested
    class GetPreferences {

        @Test
        void returnsEmptyWhenNoRecord() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());

            Optional<UserPreferences> result = service.getPreferences(TENANT, USER_ID);

            assertThat(result).isEmpty();
        }

        @Test
        void returnsExistingRecord() {
            UserPreferences prefs = makePrefs();
            prefs.setVerbosity(Verbosity.CONCISE);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            Optional<UserPreferences> result = service.getPreferences(TENANT, USER_ID);

            assertThat(result).isPresent();
            assertThat(result.get().getVerbosity()).isEqualTo(Verbosity.CONCISE);
        }
    }

    @Nested
    class UpdatePreferences {

        @Test
        void createsNewRecordWhenNoneExists() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "Be concise", Verbosity.CONCISE, null, null, null,
                    null, null,
                    true, true, false, false, false, false, false);

            assertThat(result.getCustomInstructions()).isEqualTo("Be concise");
            assertThat(result.getVerbosity()).isEqualTo(Verbosity.CONCISE);
            assertThat(result.getFormality()).isNull();
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void deepMergesOntoExistingRecord() {
            UserPreferences existing = makePrefs();
            existing.setCustomInstructions("Original instructions");
            existing.setVerbosity(Verbosity.DETAILED);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, Formality.FORMAL, null, null,
                    null, null,
                    false, false, true, false, false, false, false);

            assertThat(result.getCustomInstructions()).isEqualTo("Original instructions");
            assertThat(result.getVerbosity()).isEqualTo(Verbosity.DETAILED);
            assertThat(result.getFormality()).isEqualTo(Formality.FORMAL);
        }

        @Test
        void clearsFieldWhenProvidedAsNull() {
            UserPreferences existing = makePrefs();
            existing.setCustomInstructions("Old text");
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            assertThat(result.getCustomInstructions()).isNull();
        }

        @Test
        void rejectsCustomInstructionsExceedingMaxLength() {
            String tooLong = "x".repeat(2001);

            assertThatThrownBy(() -> updatePrefs(
                    tooLong, null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false))
                    .isInstanceOf(CustomInstructionsTooLongException.class);

            verify(repository, never()).save(any());
        }

        @Test
        void acceptsCustomInstructionsAtExactMaxLength() {
            String exact = "x".repeat(2000);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    exact, null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            assertThat(result.getCustomInstructions()).hasSize(2000);
        }

        @Test
        void rejectsInvalidLanguageTag() {
            assertThatThrownBy(() -> updatePrefs(
                    null, null, null, null, "not a valid tag!!!",
                    null, null,
                    false, false, false, false, true, false, false))
                    .isInstanceOf(InvalidLanguageTagException.class);

            verify(repository, never()).save(any());
        }

        @Test
        void acceptsValidLanguageTags() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, "ru",
                    null, null,
                    false, false, false, false, true, false, false);

            assertThat(result.getPreferredResponseLanguage()).isEqualTo("ru");
        }

        @Test
        void acceptsComplexLanguageTag() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, "en-GB",
                    null, null,
                    false, false, false, false, true, false, false);

            assertThat(result.getPreferredResponseLanguage()).isEqualTo("en-GB");
        }

        @Test
        void setsAllFieldsSimultaneously() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "My instructions", Verbosity.DETAILED, Formality.FORMAL,
                    CodeStyle.MINIMAL, "ja",
                    null, null,
                    true, true, true, true, true, false, false);

            assertThat(result.getCustomInstructions()).isEqualTo("My instructions");
            assertThat(result.getVerbosity()).isEqualTo(Verbosity.DETAILED);
            assertThat(result.getFormality()).isEqualTo(Formality.FORMAL);
            assertThat(result.getCodeStyle()).isEqualTo(CodeStyle.MINIMAL);
            assertThat(result.getPreferredResponseLanguage()).isEqualTo("ja");
        }

        @Test
        void setsAutoRoutingEnabled() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, null,
                    true, null,
                    false, false, false, false, false, true, false);

            assertThat(result.getAutoRoutingEnabled()).isTrue();
            assertThat(result.getPersonalDefaultModelId()).isNull();
        }

        @Test
        void setsPersonalDefaultModelId() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, null,
                    null, "gpt-4o",
                    false, false, false, false, false, false, true);

            assertThat(result.getPersonalDefaultModelId()).isEqualTo("gpt-4o");
            assertThat(result.getAutoRoutingEnabled()).isNull();
        }

        @Test
        void setsBothAutoRoutingAndPersonalDefault() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, null,
                    false, "claude-sonnet",
                    false, false, false, false, false, true, true);

            assertThat(result.getAutoRoutingEnabled()).isFalse();
            assertThat(result.getPersonalDefaultModelId()).isEqualTo("claude-sonnet");
        }

        @Test
        void clearsPersonalDefaultModelId() {
            UserPreferences existing = makePrefs();
            existing.setPersonalDefaultModelId("old-model");
            existing.setAutoRoutingEnabled(false);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    null, null, null, null, null,
                    null, null,
                    false, false, false, false, false, false, true);

            assertThat(result.getPersonalDefaultModelId()).isNull();
            assertThat(result.getAutoRoutingEnabled()).isFalse();
        }

        @Test
        void preservesAutoRoutingWhenNotProvided() {
            UserPreferences existing = makePrefs();
            existing.setAutoRoutingEnabled(true);
            existing.setPersonalDefaultModelId("kept-model");
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "new instructions", null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            assertThat(result.getCustomInstructions()).isEqualTo("new instructions");
            assertThat(result.getAutoRoutingEnabled()).isTrue();
            assertThat(result.getPersonalDefaultModelId()).isEqualTo("kept-model");
        }

        @Test
        void setsSendBehavior() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    SendBehavior.MODIFIER_SENDS, null, null, null, null, null, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    true, false, false, false, false, false, false,
                    false, false, false,
                    false);

            assertThat(result.getSendBehavior()).isEqualTo(SendBehavior.MODIFIER_SENDS);
        }

        @Test
        void setsMessageFontSize() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, MessageFontSize.LARGE, null, null, null, null, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, true, false, false, false, false, false,
                    false, false, false,
                    false);

            assertThat(result.getMessageFontSize()).isEqualTo(MessageFontSize.LARGE);
        }

        @Test
        void setsCodeBlockTheme() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, CodeBlockTheme.DARK, null, null, null, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, true, false, false, false, false,
                    false, false, false,
                    false);

            assertThat(result.getCodeBlockTheme()).isEqualTo(CodeBlockTheme.DARK);
        }

        @Test
        void setsAutoTitleEnabled() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, true, null, null, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, true, false, false, false,
                    false, false, false,
                    false);

            assertThat(result.getAutoTitleEnabled()).isTrue();
        }

        @Test
        void setsAutoScrollEnabled() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, false, null, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, true, false, false,
                    false, false, false,
                    false);

            assertThat(result.getAutoScrollEnabled()).isFalse();
        }

        @Test
        void setsNotificationSound() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, null, true, null,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, false, true, false,
                    false, false, false,
                    false);

            assertThat(result.getNotificationSound()).isTrue();
        }

        @Test
        void setsThinkingBlockDefault() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, null, null, ThinkingBlockDefault.ALWAYS_EXPANDED,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, false, false, true,
                    false, false, false,
                    false);

            assertThat(result.getThinkingBlockDefault()).isEqualTo(ThinkingBlockDefault.ALWAYS_EXPANDED);
        }

        @Test
        void setsAllChatPreferencesSimultaneously() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    SendBehavior.ENTER_SENDS, MessageFontSize.MEDIUM, CodeBlockTheme.AUTO,
                    true, true, false, ThinkingBlockDefault.ALWAYS_COLLAPSED,
                    null, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    true, true, true, true, true, true, true,
                    false, false, false,
                    false);

            assertThat(result.getSendBehavior()).isEqualTo(SendBehavior.ENTER_SENDS);
            assertThat(result.getMessageFontSize()).isEqualTo(MessageFontSize.MEDIUM);
            assertThat(result.getCodeBlockTheme()).isEqualTo(CodeBlockTheme.AUTO);
            assertThat(result.getAutoTitleEnabled()).isTrue();
            assertThat(result.getAutoScrollEnabled()).isTrue();
            assertThat(result.getNotificationSound()).isFalse();
            assertThat(result.getThinkingBlockDefault()).isEqualTo(ThinkingBlockDefault.ALWAYS_COLLAPSED);
        }

        @Test
        void setsNotifySharedConversation() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, null, null, null,
                    true, null, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, false, false, false,
                    true, false, false,
                    false);

            assertThat(result.getNotifySharedConversation()).isTrue();
        }

        @Test
        void setsNotifySystemAnnouncements() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, null, null, null,
                    null, false, null,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, false, false, false,
                    false, true, false,
                    false);

            assertThat(result.getNotifySystemAnnouncements()).isFalse();
        }

        @Test
        void setsNotifyQuotaWarnings() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = service.updatePreferences(
                    TENANT, USER_ID,
                    null, null, null, null, null,
                    null, null,
                    null, null, null, null, null, null, null,
                    null, null, true,
                    null,
                    false, false, false, false, false, false, false,
                    false, false, false, false, false, false, false,
                    false, false, true,
                    false);

            assertThat(result.getNotifyQuotaWarnings()).isTrue();
        }

        @Test
        void preservesNotificationPrefsWhenNotProvided() {
            UserPreferences existing = makePrefs();
            existing.setNotifySharedConversation(true);
            existing.setNotifySystemAnnouncements(false);
            existing.setNotifyQuotaWarnings(true);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "new instructions", null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            assertThat(result.getNotifySharedConversation()).isTrue();
            assertThat(result.getNotifySystemAnnouncements()).isFalse();
            assertThat(result.getNotifyQuotaWarnings()).isTrue();
        }

        @Test
        void preservesChatPreferencesWhenNotProvided() {
            UserPreferences existing = makePrefs();
            existing.setSendBehavior(SendBehavior.MODIFIER_SENDS);
            existing.setMessageFontSize(MessageFontSize.LARGE);
            existing.setNotificationSound(true);
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(existing));
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "new instructions", null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            assertThat(result.getCustomInstructions()).isEqualTo("new instructions");
            assertThat(result.getSendBehavior()).isEqualTo(SendBehavior.MODIFIER_SENDS);
            assertThat(result.getMessageFontSize()).isEqualTo(MessageFontSize.LARGE);
            assertThat(result.getNotificationSound()).isTrue();
        }

        @Test
        void setsAllFieldsIncludingModelPreferences() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserPreferences result = updatePrefs(
                    "Full config", Verbosity.DETAILED, Formality.FORMAL,
                    CodeStyle.VERBOSE, "en",
                    false, "gpt-4o",
                    true, true, true, true, true, true, true);

            assertThat(result.getCustomInstructions()).isEqualTo("Full config");
            assertThat(result.getVerbosity()).isEqualTo(Verbosity.DETAILED);
            assertThat(result.getFormality()).isEqualTo(Formality.FORMAL);
            assertThat(result.getCodeStyle()).isEqualTo(CodeStyle.VERBOSE);
            assertThat(result.getPreferredResponseLanguage()).isEqualTo("en");
            assertThat(result.getAutoRoutingEnabled()).isFalse();
            assertThat(result.getPersonalDefaultModelId()).isEqualTo("gpt-4o");
        }

        @Test
        void auditsUpdate() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());
            when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            updatePrefs(
                    "test", null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).hasToString("UPDATED");
            assertThat(entry.getResourceType()).hasToString("USER_PREFERENCE");
        }
    }

    @Nested
    class ResetPreferences {

        @Test
        void deletesExistingRecord() {
            UserPreferences prefs = makePrefs();
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            service.resetPreferences(TENANT, USER_ID);

            verify(repository).deleteByTenantIdAndUserId(TENANT, USER_ID);
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void noOpWhenNoRecord() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());

            service.resetPreferences(TENANT, USER_ID);

            verify(repository, never()).deleteByTenantIdAndUserId(any(), any());
            verify(auditService, never()).record(any(AuditEntry.class));
        }

        @Test
        void auditsReset() {
            UserPreferences prefs = makePrefs();
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            service.resetPreferences(TENANT, USER_ID);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            assertThat(captor.getValue().getAction()).hasToString("PREFERENCES_RESET");
        }
    }

    @Nested
    class AdminRead {

        @Test
        void returnsCustomInstructions() {
            UserPreferences prefs = makePrefs();
            prefs.setCustomInstructions("Admin-visible text");
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            Optional<String> result = service.getCustomInstructionsForAdmin(TENANT, USER_ID, ADMIN_ID);

            assertThat(result).contains("Admin-visible text");
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void returnsEmptyWhenNoPreferences() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());

            Optional<String> result = service.getCustomInstructionsForAdmin(TENANT, USER_ID, ADMIN_ID);

            assertThat(result).isEmpty();
            verify(auditService).record(any(AuditEntry.class));
        }

        @Test
        void returnsEmptyWhenCustomInstructionsNull() {
            UserPreferences prefs = makePrefs();
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.of(prefs));

            Optional<String> result = service.getCustomInstructionsForAdmin(TENANT, USER_ID, ADMIN_ID);

            assertThat(result).isEmpty();
        }

        @Test
        void auditsAdminRead() {
            when(repository.findByTenantIdAndUserId(TENANT, USER_ID)).thenReturn(Optional.empty());

            service.getCustomInstructionsForAdmin(TENANT, USER_ID, ADMIN_ID);

            ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
            verify(auditService).record(captor.capture());
            AuditEntry entry = captor.getValue();
            assertThat(entry.getAction()).hasToString("ADMIN_READ");
            assertThat(entry.getActorId()).isEqualTo(ADMIN_ID);
        }
    }

    @Nested
    class AdminConfigLoading {

        @Test
        void loadAdminConfigReturnsConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("customInstructionsEnabled", true);
            when(adminConfigService.readSafe(UserPreferencesService.ADMIN_CONFIG_KEY))
                    .thenReturn(new ConfigResult.Loaded<>(config));

            assertThat(service.loadAdminConfig()).isEqualTo(new ConfigResult.Loaded<>(config));
        }

        @Test
        void loadAdminConfigReportsFailureAsUnavailable() {
            when(adminConfigService.readSafe(any())).thenThrow(new RuntimeException("fail"));

            assertThat(service.loadAdminConfig()).isInstanceOf(ConfigResult.Unavailable.class);
        }

        @Test
        void customInstructionsDefaultToAllowedOnlyForAbsentConfiguration() {
            assertThat(service.checkCustomInstructionsEnabled(new ConfigResult.Absent<>())).isTrue();
            assertThat(service.checkCustomInstructionsEnabled(new ConfigResult.Unavailable<>("unavailable"))).isFalse();
            assertThat(service.checkCustomInstructionsEnabled(null)).isFalse();
        }

        @Test
        void resolveTemplateFromConfigReturnsDefaultForNullConfig() {
            String result = service.resolveTemplateFromConfig(null, "verbosity.concise", "fallback");

            assertThat(result).isEqualTo("fallback");
        }

        @Test
        void resolveTemplateFromConfigReturnsOverrideFromConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            ObjectNode templates = config.putObject("templates");
            ObjectNode verbosity = templates.putObject("verbosity");
            verbosity.put("concise", "Be brief!");

            String result = service.resolveTemplateFromConfig(Optional.of(config), "verbosity.concise", "default");

            assertThat(result).isEqualTo("Be brief!");
        }
    }

    @Nested
    class CustomInstructionsEnabledFlag {

        @Test
        void returnsTrueByDefault() {
            when(adminConfigService.readSafe(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(new ConfigResult.Absent<>());

            assertThat(service.isCustomInstructionsEnabled(TENANT)).isTrue();
        }

        @Test
        void readsFalseFromAdminConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("customInstructionsEnabled", false);
            when(adminConfigService.readSafe(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(new ConfigResult.Loaded<>(config));

            assertThat(service.isCustomInstructionsEnabled(TENANT)).isFalse();
        }

        @Test
        void readsTrueFromAdminConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("customInstructionsEnabled", true);
            when(adminConfigService.readSafe(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(new ConfigResult.Loaded<>(config));

            assertThat(service.isCustomInstructionsEnabled(TENANT)).isTrue();
        }

        @Test
        void defaultsToDisabledOnPolicyResolutionFailure() {
            when(adminConfigService.readSafe(any())).thenThrow(new RuntimeException("fail"));

            assertThat(service.isCustomInstructionsEnabled(TENANT)).isFalse();
        }
    }

    @Nested
    class MaxLengthResolution {

        @Test
        void returnsDefaultWhenNoConfig() {
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.empty());

            assertThat(service.resolveMaxCustomInstructionsLength(TENANT)).isEqualTo(2000);
        }

        @Test
        void readsOverrideFromConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("maxCustomInstructionsLength", 500);
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.of(config));

            assertThat(service.resolveMaxCustomInstructionsLength(TENANT)).isEqualTo(500);
        }

        @Test
        void usesMaxLengthOverrideForValidation() {
            ObjectNode config = objectMapper.createObjectNode();
            config.put("maxCustomInstructionsLength", 100);
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.of(config));

            String tooLong = "x".repeat(101);
            assertThatThrownBy(() -> updatePrefs(
                    tooLong, null, null, null, null,
                    null, null,
                    true, false, false, false, false, false, false))
                    .isInstanceOf(CustomInstructionsTooLongException.class);
        }
    }

    @Nested
    class TemplateResolution {

        @Test
        void returnsDefaultWhenNoConfig() {
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.empty());

            String result = service.resolveTemplate(TENANT, "verbosity.concise", "default-text");

            assertThat(result).isEqualTo("default-text");
        }

        @Test
        void returnsOverrideFromConfig() {
            ObjectNode config = objectMapper.createObjectNode();
            ObjectNode templates = config.putObject("templates");
            ObjectNode verbosity = templates.putObject("verbosity");
            verbosity.put("concise", "Be brief!");
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.of(config));

            String result = service.resolveTemplate(TENANT, "verbosity.concise", "default");

            assertThat(result).isEqualTo("Be brief!");
        }

        @Test
        void fallsBackToDefaultOnException() {
            when(adminConfigService.read(any())).thenThrow(new RuntimeException("fail"));

            String result = service.resolveTemplate(TENANT, "verbosity.concise", "fallback");

            assertThat(result).isEqualTo("fallback");
        }

        @Test
        void fallsBackWhenPathNotFound() {
            ObjectNode config = objectMapper.createObjectNode();
            config.putObject("templates");
            when(adminConfigService.read(eq(UserPreferencesService.ADMIN_CONFIG_KEY)))
                    .thenReturn(Optional.of(config));

            String result = service.resolveTemplate(TENANT, "verbosity.concise", "fallback");

            assertThat(result).isEqualTo("fallback");
        }
    }

    @Nested
    class LanguageTagValidation {

        @Test
        void acceptsSimpleLanguageCode() {
            assertThat(UserPreferencesService.isValidLanguageTag("en")).isTrue();
            assertThat(UserPreferencesService.isValidLanguageTag("ru")).isTrue();
            assertThat(UserPreferencesService.isValidLanguageTag("ja")).isTrue();
        }

        @Test
        void acceptsLanguageWithRegion() {
            assertThat(UserPreferencesService.isValidLanguageTag("en-GB")).isTrue();
            assertThat(UserPreferencesService.isValidLanguageTag("pt-BR")).isTrue();
            assertThat(UserPreferencesService.isValidLanguageTag("zh-Hans")).isTrue();
        }

        @Test
        void rejectsInvalidTags() {
            assertThat(UserPreferencesService.isValidLanguageTag("")).isFalse();
            assertThat(UserPreferencesService.isValidLanguageTag("   ")).isFalse();
            assertThat(UserPreferencesService.isValidLanguageTag(null)).isFalse();
            assertThat(UserPreferencesService.isValidLanguageTag("123")).isFalse();
            assertThat(UserPreferencesService.isValidLanguageTag("en_US")).isFalse();
            assertThat(UserPreferencesService.isValidLanguageTag("a")).isFalse();
        }

        @Test
        void rejectsExcessivelyLongTag() {
            assertThat(UserPreferencesService.isValidLanguageTag("x".repeat(65))).isFalse();
        }
    }

    @Nested
    class EscapeJson {

        @Test
        void escapesSpecialCharacters() {
            assertThat(UserPreferencesService.escapeJson("a\"b")).isEqualTo("a\\\"b");
            assertThat(UserPreferencesService.escapeJson("a\\b")).isEqualTo("a\\\\b");
            assertThat(UserPreferencesService.escapeJson("a\nb")).isEqualTo("a\\nb");
            assertThat(UserPreferencesService.escapeJson("a\tb")).isEqualTo("a\\tb");
        }

        @Test
        void handlesNull() {
            assertThat(UserPreferencesService.escapeJson(null)).isEmpty();
        }

        @Test
        void escapesControlCharacters() {
            assertThat(UserPreferencesService.escapeJson("\u0000")).isEqualTo("\\u0000");
            assertThat(UserPreferencesService.escapeJson("\u001f")).isEqualTo("\\u001f");
        }
    }

    @Nested
    class EntityBehavior {

        @Test
        void isEmptyWhenAllFieldsNull() {
            UserPreferences prefs = makePrefs();
            assertThat(prefs.isEmpty()).isTrue();
        }

        @Test
        void isNotEmptyWithCustomInstructions() {
            UserPreferences prefs = makePrefs();
            prefs.setCustomInstructions("test");
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithVerbosity() {
            UserPreferences prefs = makePrefs();
            prefs.setVerbosity(Verbosity.CONCISE);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithLanguage() {
            UserPreferences prefs = makePrefs();
            prefs.setPreferredResponseLanguage("ru");
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithAutoRouting() {
            UserPreferences prefs = makePrefs();
            prefs.setAutoRoutingEnabled(true);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithPersonalDefaultModelId() {
            UserPreferences prefs = makePrefs();
            prefs.setPersonalDefaultModelId("gpt-4o");
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isEmptyWithBlankPersonalDefaultModelId() {
            UserPreferences prefs = makePrefs();
            prefs.setPersonalDefaultModelId("   ");
            assertThat(prefs.isEmpty()).isTrue();
        }

        @Test
        void isNotEmptyWithSendBehavior() {
            UserPreferences prefs = makePrefs();
            prefs.setSendBehavior(SendBehavior.ENTER_SENDS);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithMessageFontSize() {
            UserPreferences prefs = makePrefs();
            prefs.setMessageFontSize(MessageFontSize.LARGE);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithCodeBlockTheme() {
            UserPreferences prefs = makePrefs();
            prefs.setCodeBlockTheme(CodeBlockTheme.DARK);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithAutoTitleEnabled() {
            UserPreferences prefs = makePrefs();
            prefs.setAutoTitleEnabled(true);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithAutoScrollEnabled() {
            UserPreferences prefs = makePrefs();
            prefs.setAutoScrollEnabled(false);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithNotificationSound() {
            UserPreferences prefs = makePrefs();
            prefs.setNotificationSound(true);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithThinkingBlockDefault() {
            UserPreferences prefs = makePrefs();
            prefs.setThinkingBlockDefault(ThinkingBlockDefault.AUTO_COLLAPSE);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithNotifySharedConversation() {
            UserPreferences prefs = makePrefs();
            prefs.setNotifySharedConversation(true);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithNotifySystemAnnouncements() {
            UserPreferences prefs = makePrefs();
            prefs.setNotifySystemAnnouncements(false);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void isNotEmptyWithNotifyQuotaWarnings() {
            UserPreferences prefs = makePrefs();
            prefs.setNotifyQuotaWarnings(true);
            assertThat(prefs.isEmpty()).isFalse();
        }

        @Test
        void equalsAndHashCodeOnId() {
            UserPreferences a = makePrefs();
            UserPreferences b = makePrefs();
            assertThat(a).isNotEqualTo(b);
            assertThat(a).isEqualTo(a);
        }

        @Test
        void toStringExcludesInstructions() {
            UserPreferences prefs = makePrefs();
            prefs.setCustomInstructions("sensitive data");
            String str = prefs.toString();
            assertThat(str).doesNotContain("sensitive data");
            assertThat(str).contains("UserPreferences{");
        }
    }
}
