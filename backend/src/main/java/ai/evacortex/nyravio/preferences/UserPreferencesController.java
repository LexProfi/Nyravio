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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/preferences")
public class UserPreferencesController {

    private final UserPreferencesService preferencesService;

    public UserPreferencesController(UserPreferencesService preferencesService) {
        this.preferencesService = preferencesService;
    }

    @GetMapping
    public ResponseEntity<UserPreferencesResponse> get(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int maxLength = preferencesService.resolveMaxCustomInstructionsLength(claims.tenantId());
        Optional<UserPreferences> prefs = preferencesService.getPreferences(
                claims.tenantId(), claims.subject());
        if (prefs.isEmpty()) {
            return ResponseEntity.ok(UserPreferencesResponse.empty(maxLength, preferencesService.isCustomInstructionsEnabled(claims.tenantId())));
        }
        return ResponseEntity.ok(UserPreferencesResponse.from(prefs.get(), maxLength, preferencesService.isCustomInstructionsEnabled(claims.tenantId())));
    }

    @PutMapping
    public ResponseEntity<UserPreferencesResponse> update(
            @RequestBody JsonNode body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        boolean ciProvided = body.has("customInstructions");
        boolean verbosityProvided = body.has("verbosity");
        boolean formalityProvided = body.has("formality");
        boolean codeStyleProvided = body.has("codeStyle");
        boolean languageProvided = body.has("preferredResponseLanguage");
        boolean autoRoutingProvided = body.has("autoRoutingEnabled");
        boolean personalDefaultProvided = body.has("personalDefaultModelId");
        boolean sendBehaviorProvided = body.has("sendBehavior");
        boolean messageFontSizeProvided = body.has("messageFontSize");
        boolean codeBlockThemeProvided = body.has("codeBlockTheme");
        boolean autoTitleProvided = body.has("autoTitleEnabled");
        boolean autoScrollProvided = body.has("autoScrollEnabled");
        boolean notificationSoundProvided = body.has("notificationSound");
        boolean thinkingBlockDefaultProvided = body.has("thinkingBlockDefault");
        boolean notifySharedConversationProvided = body.has("notifySharedConversation");
        boolean notifySystemAnnouncementsProvided = body.has("notifySystemAnnouncements");
        boolean notifyQuotaWarningsProvided = body.has("notifyQuotaWarnings");
        boolean customKeybindingsProvided = body.has("customKeybindings");

        String customInstructions = ciProvided ? nodeToString(body.get("customInstructions")) : null;
        Verbosity verbosity = verbosityProvided ? parseEnum(Verbosity.class, body.get("verbosity")) : null;
        Formality formality = formalityProvided ? parseEnum(Formality.class, body.get("formality")) : null;
        CodeStyle codeStyle = codeStyleProvided ? parseEnum(CodeStyle.class, body.get("codeStyle")) : null;
        String language = languageProvided ? nodeToString(body.get("preferredResponseLanguage")) : null;
        Boolean autoRoutingEnabled = autoRoutingProvided ? nodeToBoolean(body.get("autoRoutingEnabled")) : null;
        String personalDefaultModelId = personalDefaultProvided ? nodeToString(body.get("personalDefaultModelId")) : null;
        SendBehavior sendBehavior = sendBehaviorProvided ? parseEnum(SendBehavior.class, body.get("sendBehavior")) : null;
        MessageFontSize messageFontSize = messageFontSizeProvided ? parseEnum(MessageFontSize.class, body.get("messageFontSize")) : null;
        CodeBlockTheme codeBlockTheme = codeBlockThemeProvided ? parseEnum(CodeBlockTheme.class, body.get("codeBlockTheme")) : null;
        Boolean autoTitleEnabled = autoTitleProvided ? nodeToBoolean(body.get("autoTitleEnabled")) : null;
        Boolean autoScrollEnabled = autoScrollProvided ? nodeToBoolean(body.get("autoScrollEnabled")) : null;
        Boolean notificationSound = notificationSoundProvided ? nodeToBoolean(body.get("notificationSound")) : null;
        ThinkingBlockDefault thinkingBlockDefault = thinkingBlockDefaultProvided ? parseEnum(ThinkingBlockDefault.class, body.get("thinkingBlockDefault")) : null;
        Boolean notifySharedConversation = notifySharedConversationProvided ? nodeToBoolean(body.get("notifySharedConversation")) : null;
        Boolean notifySystemAnnouncements = notifySystemAnnouncementsProvided ? nodeToBoolean(body.get("notifySystemAnnouncements")) : null;
        Boolean notifyQuotaWarnings = notifyQuotaWarningsProvided ? nodeToBoolean(body.get("notifyQuotaWarnings")) : null;
        String customKeybindings = customKeybindingsProvided ? nodeToString(body.get("customKeybindings")) : null;

        UserPreferences saved = preferencesService.updatePreferences(
                claims.tenantId(), claims.subject(),
                customInstructions, verbosity, formality, codeStyle, language,
                autoRoutingEnabled, personalDefaultModelId,
                sendBehavior, messageFontSize, codeBlockTheme,
                autoTitleEnabled, autoScrollEnabled, notificationSound,
                thinkingBlockDefault,
                notifySharedConversation, notifySystemAnnouncements, notifyQuotaWarnings,
                customKeybindings,
                ciProvided, verbosityProvided, formalityProvided, codeStyleProvided, languageProvided,
                autoRoutingProvided, personalDefaultProvided,
                sendBehaviorProvided, messageFontSizeProvided, codeBlockThemeProvided,
                autoTitleProvided, autoScrollProvided, notificationSoundProvided,
                thinkingBlockDefaultProvided,
                notifySharedConversationProvided, notifySystemAnnouncementsProvided,
                notifyQuotaWarningsProvided,
                customKeybindingsProvided);

        int maxLength = preferencesService.resolveMaxCustomInstructionsLength(claims.tenantId());
        return ResponseEntity.ok(UserPreferencesResponse.from(saved, maxLength, preferencesService.isCustomInstructionsEnabled(claims.tenantId())));
    }

    @DeleteMapping
    public ResponseEntity<Void> reset(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        preferencesService.resetPreferences(claims.tenantId(), claims.subject());
        return ResponseEntity.noContent().build();
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    private static String nodeToString(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isString() ? node.asString() : node.toString();
    }

    private static Boolean nodeToBoolean(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return Boolean.valueOf(node.toString().strip());
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.isString() ? node.asString() : node.toString();
        try {
            return Enum.valueOf(enumType, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Invalid value '" + value.strip() + "' for " + enumType.getSimpleName());
        }
    }
}
