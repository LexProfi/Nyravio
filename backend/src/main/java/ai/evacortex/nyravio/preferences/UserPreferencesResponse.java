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

import java.time.Instant;

public record UserPreferencesResponse(
        String customInstructions,
        String verbosity,
        String formality,
        String codeStyle,
        String preferredResponseLanguage,
        Boolean autoRoutingEnabled,
        String personalDefaultModelId,
        String sendBehavior,
        String messageFontSize,
        String codeBlockTheme,
        Boolean autoTitleEnabled,
        Boolean autoScrollEnabled,
        Boolean notificationSound,
        String thinkingBlockDefault,
        Boolean notifySharedConversation,
        Boolean notifySystemAnnouncements,
        Boolean notifyQuotaWarnings,
        String customKeybindings,
        int maxCustomInstructionsLength,
        boolean customInstructionsEnabled,
        Instant updatedAt
) {

    public static UserPreferencesResponse from(UserPreferences prefs, int maxLength, boolean enabled) {
        return new UserPreferencesResponse(
                prefs.getCustomInstructions(),
                prefs.getVerbosity() != null ? prefs.getVerbosity().name() : null,
                prefs.getFormality() != null ? prefs.getFormality().name() : null,
                prefs.getCodeStyle() != null ? prefs.getCodeStyle().name() : null,
                prefs.getPreferredResponseLanguage(),
                prefs.getAutoRoutingEnabled(),
                prefs.getPersonalDefaultModelId(),
                prefs.getSendBehavior() != null ? prefs.getSendBehavior().name() : null,
                prefs.getMessageFontSize() != null ? prefs.getMessageFontSize().name() : null,
                prefs.getCodeBlockTheme() != null ? prefs.getCodeBlockTheme().name() : null,
                prefs.getAutoTitleEnabled(),
                prefs.getAutoScrollEnabled(),
                prefs.getNotificationSound(),
                prefs.getThinkingBlockDefault() != null ? prefs.getThinkingBlockDefault().name() : null,
                prefs.getNotifySharedConversation(),
                prefs.getNotifySystemAnnouncements(),
                prefs.getNotifyQuotaWarnings(),
                prefs.getCustomKeybindings(),
                maxLength, enabled,
                prefs.getUpdatedAt());
    }

    public static UserPreferencesResponse empty(int maxLength, boolean enabled) {
        return new UserPreferencesResponse(
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null,
                null, null, null, null,
                maxLength, enabled, null);
    }
}
