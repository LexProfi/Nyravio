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

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.admin.ConfigResult;
import ai.evacortex.nyravio.llm.PromptPipeline;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class UserPreferencesService {

    private static final Logger log = LoggerFactory.getLogger(UserPreferencesService.class);

    static final String ADMIN_CONFIG_KEY = "user-preferences";

    static final String DEFAULT_VERBOSITY_CONCISE = "Prefer concise answers while retaining essential details.";
    static final String DEFAULT_VERBOSITY_DETAILED = "Explain in depth, using examples and edge cases where useful.";
    static final String DEFAULT_FORMALITY_CASUAL = "Use a relaxed conversational tone.";
    static final String DEFAULT_FORMALITY_FORMAL = "Use precise, professional language.";
    static final String DEFAULT_CODE_STYLE_MINIMAL = "Keep code lean while preserving required setup and error handling.";
    static final String DEFAULT_CODE_STYLE_VERBOSE = "Document interfaces and non-obvious logic. Include useful types and error handling.";
    static final String DEFAULT_LANGUAGE_TEMPLATE = "{language}.";

    public static java.util.Map<String, String> templateDefaults() {
        return java.util.Map.of("verbosity.concise", DEFAULT_VERBOSITY_CONCISE,
                "verbosity.detailed", DEFAULT_VERBOSITY_DETAILED,
                "formality.casual", DEFAULT_FORMALITY_CASUAL, "formality.formal", DEFAULT_FORMALITY_FORMAL,
                "codeStyle.minimal", DEFAULT_CODE_STYLE_MINIMAL, "codeStyle.verbose", DEFAULT_CODE_STYLE_VERBOSE,
                "language", DEFAULT_LANGUAGE_TEMPLATE);
    }

    private final UserPreferencesRepository repository;
    private final AdminConfigService adminConfigService;
    private final AuditService auditService;
    private final UserPreferencesProperties properties;

    public UserPreferencesService(UserPreferencesRepository repository,
                                  AdminConfigService adminConfigService,
                                  AuditService auditService,
                                  UserPreferencesProperties properties) {
        this.repository = repository;
        this.adminConfigService = adminConfigService;
        this.auditService = auditService;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public Optional<UserPreferences> getPreferences(String tenantId, String userId) {
        return repository.findByTenantIdAndUserId(tenantId, userId);
    }

    @Transactional
    public UserPreferences updatePreferences(String tenantId, String userId,
                                             String customInstructions,
                                             Verbosity verbosity,
                                             Formality formality,
                                             CodeStyle codeStyle,
                                             String preferredResponseLanguage,
                                             Boolean autoRoutingEnabled,
                                             String personalDefaultModelId,
                                             SendBehavior sendBehavior,
                                             MessageFontSize messageFontSize,
                                             CodeBlockTheme codeBlockTheme,
                                             Boolean autoTitleEnabled,
                                             Boolean autoScrollEnabled,
                                             Boolean notificationSound,
                                             ThinkingBlockDefault thinkingBlockDefault,
                                             Boolean notifySharedConversation,
                                             Boolean notifySystemAnnouncements,
                                             Boolean notifyQuotaWarnings,
                                             String customKeybindings,
                                             boolean customInstructionsProvided,
                                             boolean verbosityProvided,
                                             boolean formalityProvided,
                                             boolean codeStyleProvided,
                                             boolean languageProvided,
                                             boolean autoRoutingProvided,
                                             boolean personalDefaultProvided,
                                             boolean sendBehaviorProvided,
                                             boolean messageFontSizeProvided,
                                             boolean codeBlockThemeProvided,
                                             boolean autoTitleProvided,
                                             boolean autoScrollProvided,
                                             boolean notificationSoundProvided,
                                             boolean thinkingBlockDefaultProvided,
                                             boolean notifySharedConversationProvided,
                                             boolean notifySystemAnnouncementsProvided,
                                             boolean notifyQuotaWarningsProvided,
                                             boolean customKeybindingsProvided) {
        int maxLength = resolveMaxCustomInstructionsLength(tenantId);
        if (customInstructionsProvided && customInstructions != null
                && customInstructions.length() > maxLength) {
            throw new CustomInstructionsTooLongException(maxLength);
        }

        if (languageProvided && preferredResponseLanguage != null
                && !preferredResponseLanguage.isBlank()
                && !isValidLanguageTag(preferredResponseLanguage)) {
            throw new InvalidLanguageTagException(preferredResponseLanguage);
        }

        UserPreferences prefs = repository.findByTenantIdAndUserId(tenantId, userId)
                .orElseGet(() -> new UserPreferences(tenantId, userId));

        if (customInstructionsProvided) {
            prefs.setCustomInstructions(customInstructions);
        }
        if (verbosityProvided) {
            prefs.setVerbosity(verbosity);
        }
        if (formalityProvided) {
            prefs.setFormality(formality);
        }
        if (codeStyleProvided) {
            prefs.setCodeStyle(codeStyle);
        }
        if (languageProvided) {
            prefs.setPreferredResponseLanguage(preferredResponseLanguage == null ? null : preferredResponseLanguage.strip());
        }
        if (autoRoutingProvided) {
            prefs.setAutoRoutingEnabled(autoRoutingEnabled);
        }
        if (personalDefaultProvided) {
            prefs.setPersonalDefaultModelId(personalDefaultModelId);
        }
        if (sendBehaviorProvided) {
            prefs.setSendBehavior(sendBehavior);
        }
        if (messageFontSizeProvided) {
            prefs.setMessageFontSize(messageFontSize);
        }
        if (codeBlockThemeProvided) {
            prefs.setCodeBlockTheme(codeBlockTheme);
        }
        if (autoTitleProvided) {
            prefs.setAutoTitleEnabled(autoTitleEnabled);
        }
        if (autoScrollProvided) {
            prefs.setAutoScrollEnabled(autoScrollEnabled);
        }
        if (notificationSoundProvided) {
            prefs.setNotificationSound(notificationSound);
        }
        if (thinkingBlockDefaultProvided) {
            prefs.setThinkingBlockDefault(thinkingBlockDefault);
        }
        if (notifySharedConversationProvided) {
            prefs.setNotifySharedConversation(notifySharedConversation);
        }
        if (notifySystemAnnouncementsProvided) {
            prefs.setNotifySystemAnnouncements(notifySystemAnnouncements);
        }
        if (notifyQuotaWarningsProvided) {
            prefs.setNotifyQuotaWarnings(notifyQuotaWarnings);
        }
        if (customKeybindingsProvided) {
            prefs.setCustomKeybindings(customKeybindings);
        }

        UserPreferences saved = repository.save(prefs);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED, AuditResourceType.USER_PREFERENCE)
                .actorId(userId)
                .resourceId(saved.getId())
                .details("{\"userId\":\"" + escapeJson(userId) + "\"}")
                .build());

        return saved;
    }

    @Transactional
    public void resetPreferences(String tenantId, String userId) {
        Optional<UserPreferences> existing = repository.findByTenantIdAndUserId(tenantId, userId);
        if (existing.isEmpty()) {
            return;
        }

        String resourceId = existing.get().getId();
        repository.deleteByTenantIdAndUserId(tenantId, userId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.PREFERENCES_RESET, AuditResourceType.USER_PREFERENCE)
                .actorId(userId)
                .resourceId(resourceId)
                .details("{\"userId\":\"" + escapeJson(userId) + "\"}")
                .build());
    }

    @Transactional
    public Optional<String> getCustomInstructionsForAdmin(String tenantId, String targetUserId, String adminId) {
        Optional<UserPreferences> prefs = repository.findByTenantIdAndUserId(tenantId, targetUserId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ADMIN_READ, AuditResourceType.USER_PREFERENCE)
                .actorId(adminId)
                .resourceId(targetUserId)
                .details("{\"targetUserId\":\"" + escapeJson(targetUserId) + "\"}")
                .build());

        return prefs.map(UserPreferences::getCustomInstructions);
    }

    ConfigResult<JsonNode> loadAdminConfig() {
        try {
            return adminConfigService.readSafe(ADMIN_CONFIG_KEY);
        } catch (RuntimeException failure) {
            PromptPipeline.preserveCancellation(failure);
            return new ConfigResult.Unavailable<>("Preferences policy lookup failed");
        }
    }

    boolean checkCustomInstructionsEnabled(ConfigResult<JsonNode> config) {
        if (config instanceof ConfigResult.Absent<JsonNode>) {
            return true;
        }
        if (!(config instanceof ConfigResult.Loaded<JsonNode> loaded) || !loaded.value().isObject()) {
            return false;
        }
        JsonNode enabled = loaded.value().get("customInstructionsEnabled");
        return enabled == null || (enabled.isBoolean() && enabled.booleanValue());
    }

    String resolveTemplateFromConfig(Optional<JsonNode> config, String templatePath, String defaultValue) {
        if (config == null || config.isEmpty()) {
            return defaultValue;
        }
        JsonNode templatesNode = config.get().get("templates");
        if (templatesNode != null) {
            JsonNode resolved = resolveNestedPath(templatesNode, templatePath);
            if (resolved != null && resolved.isString()) {
                String value = resolved.asString();
                if (!value.isBlank()) {
                    return value;
                }
            }
        }
        return defaultValue;
    }

    public boolean isCustomInstructionsEnabled(String tenantId) {
        return checkCustomInstructionsEnabled(loadAdminConfig());
    }

    public int resolveMaxCustomInstructionsLength(String tenantId) {
        try {
            Optional<JsonNode> config = adminConfigService.read(ADMIN_CONFIG_KEY);
            if (config.isPresent()) {
                JsonNode maxLengthNode = config.get().get("maxCustomInstructionsLength");
                if (maxLengthNode != null && maxLengthNode.isNumber()) {
                    int value = maxLengthNode.intValue();
                    if (value > 0) {
                        return value;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to read max custom instructions length, using default", e);
        }
        return properties.maxCustomInstructionsLength();
    }

    public String resolveTemplate(String tenantId, String templatePath, String defaultValue) {
        try {
            return resolveTemplateFromConfig(adminConfigService.read(ADMIN_CONFIG_KEY), templatePath, defaultValue);
        } catch (Exception e) {
            log.warn("Failed to resolve template '{}', using default", templatePath, e);
            return defaultValue;
        }
    }

    private JsonNode resolveNestedPath(JsonNode root, String dotPath) {
        String[] parts = dotPath.split("\\.");
        JsonNode current = root;
        for (String part : parts) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(part);
        }
        return current;
    }

    static boolean isValidLanguageTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return false;
        }
        String normalized = tag.strip();
        if (normalized.length() > 64) {
            return false;
        }
        try {
            new java.util.Locale.Builder().setLanguageTag(normalized);
            return true;
        } catch (java.util.IllformedLocaleException invalid) {
            return false;
        }
    }

    static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
