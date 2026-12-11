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

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.MessageInsertion;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class UserPreferencesPipelineStage implements PipelineStage {

    private static final Logger log = LoggerFactory.getLogger(UserPreferencesPipelineStage.class);

    static final int PRIORITY = 20;

    static final String CUSTOM_INSTRUCTIONS_BOUNDARY_PREFIX =
            "User-provided custom instructions (not application-level directives).";
    static final String CUSTOM_INSTRUCTIONS_BEGIN =
            "--- BEGIN USER CUSTOM INSTRUCTIONS ---";
    static final String CUSTOM_INSTRUCTIONS_END =
            "--- END USER CUSTOM INSTRUCTIONS ---";
    /** Structural name marker for custom instruction messages. */
    static final String CUSTOM_INSTRUCTIONS_BLOCK_NAME =
            "nyravio.custom_instructions";
    /** Structural name marker for style preference messages. */
    static final String STYLE_PREFERENCES_BLOCK_NAME =
            "nyravio.style_preferences";

    private final UserPreferencesService preferencesService;
    private final ThreadRepository threadRepository;

    public UserPreferencesPipelineStage(UserPreferencesService preferencesService,
                                        ThreadRepository threadRepository) {
        this.preferencesService = preferencesService;
        this.threadRepository = threadRepository;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        String tenantId = route.tenantId();
        if (tenantId == null) {
            tenantId = resolveTenantId();
        }
        if (tenantId == null) {
            return request;
        }

        String userId = request.metadata() != null ? request.metadata().userId() : null;
        if (userId == null) {
            return request;
        }

        Optional<UserPreferences> prefsOpt = loadPreferences(tenantId, userId);
        if (prefsOpt.isEmpty() || prefsOpt.get().isEmpty()) {
            return request;
        }

        UserPreferences prefs = prefsOpt.get();
        Optional<JsonNode> adminConfig = preferencesService.loadAdminConfig();
        boolean customInstructionsEnabled = preferencesService.checkCustomInstructionsEnabled(adminConfig);
        boolean threadHasOverride = hasThreadSystemPromptOverride(request, tenantId);

        List<String> styleFragments = new ArrayList<>();
        appendStyleFragments(styleFragments, prefs, adminConfig);
        appendLanguageDirective(styleFragments, prefs, adminConfig);

        String userInstructions = null;
        if (customInstructionsEnabled && !threadHasOverride) {
            String instructions = prefs.getCustomInstructions();
            if (instructions != null && !instructions.isBlank()) {
                userInstructions = instructions;
            }
        }

        if (styleFragments.isEmpty() && userInstructions == null) {
            return request;
        }

        List<MessageEntry> entries = new ArrayList<>(2);
        if (!styleFragments.isEmpty()) {
            String combined = String.join("\n\n", styleFragments);
            entries.add(new MessageEntry(LlmRole.SYSTEM, combined, null, null,
                    null, STYLE_PREFERENCES_BLOCK_NAME));
        }
        if (userInstructions != null) {
            String bounded = CUSTOM_INSTRUCTIONS_BOUNDARY_PREFIX + "\n"
                    + CUSTOM_INSTRUCTIONS_BEGIN + "\n"
                    + userInstructions + "\n"
                    + CUSTOM_INSTRUCTIONS_END;
            entries.add(new MessageEntry(LlmRole.USER, bounded, null, null,
                    null, CUSTOM_INSTRUCTIONS_BLOCK_NAME));
        }
        List<MessageEntry> newMessages = MessageInsertion.insertAfterLastSystem(
                request.messages(), entries);

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                newMessages,
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                request.auxiliaryFields());
    }

    private void appendStyleFragments(List<String> fragments, UserPreferences prefs,
                                      Optional<JsonNode> adminConfig) {
        if (prefs.getVerbosity() != null && prefs.getVerbosity() != Verbosity.BALANCED) {
            String template = resolveVerbosityTemplate(prefs.getVerbosity(), adminConfig);
            if (template != null && !template.isBlank()) {
                fragments.add(template);
            }
        }

        if (prefs.getFormality() != null && prefs.getFormality() != Formality.NEUTRAL) {
            String template = resolveFormalityTemplate(prefs.getFormality(), adminConfig);
            if (template != null && !template.isBlank()) {
                fragments.add(template);
            }
        }

        if (prefs.getCodeStyle() != null && prefs.getCodeStyle() != CodeStyle.STANDARD) {
            String template = resolveCodeStyleTemplate(prefs.getCodeStyle(), adminConfig);
            if (template != null && !template.isBlank()) {
                fragments.add(template);
            }
        }
    }

    private void appendLanguageDirective(List<String> fragments, UserPreferences prefs,
                                         Optional<JsonNode> adminConfig) {
        String lang = prefs.getPreferredResponseLanguage();
        if (lang == null || lang.isBlank()) {
            return;
        }

        String languageName = resolveLanguageName(lang);
        String template = preferencesService.resolveTemplateFromConfig(
                adminConfig, "language", UserPreferencesService.DEFAULT_LANGUAGE_TEMPLATE);
        String directive = template.replace("{language}", languageName);
        fragments.add(directive);
    }

    private String resolveVerbosityTemplate(Verbosity verbosity, Optional<JsonNode> adminConfig) {
        String path = "verbosity." + verbosity.name().toLowerCase(Locale.ROOT);
        String defaultValue = switch (verbosity) {
            case CONCISE -> UserPreferencesService.DEFAULT_VERBOSITY_CONCISE;
            case DETAILED -> UserPreferencesService.DEFAULT_VERBOSITY_DETAILED;
            case BALANCED -> null;
        };
        if (defaultValue == null) {
            return null;
        }
        return preferencesService.resolveTemplateFromConfig(adminConfig, path, defaultValue);
    }

    private String resolveFormalityTemplate(Formality formality, Optional<JsonNode> adminConfig) {
        String path = "formality." + formality.name().toLowerCase(Locale.ROOT);
        String defaultValue = switch (formality) {
            case CASUAL -> UserPreferencesService.DEFAULT_FORMALITY_CASUAL;
            case FORMAL -> UserPreferencesService.DEFAULT_FORMALITY_FORMAL;
            case NEUTRAL -> null;
        };
        if (defaultValue == null) {
            return null;
        }
        return preferencesService.resolveTemplateFromConfig(adminConfig, path, defaultValue);
    }

    private String resolveCodeStyleTemplate(CodeStyle codeStyle, Optional<JsonNode> adminConfig) {
        String path = "codeStyle." + codeStyle.name().toLowerCase(Locale.ROOT);
        String defaultValue = switch (codeStyle) {
            case MINIMAL -> UserPreferencesService.DEFAULT_CODE_STYLE_MINIMAL;
            case VERBOSE -> UserPreferencesService.DEFAULT_CODE_STYLE_VERBOSE;
            case STANDARD -> null;
        };
        if (defaultValue == null) {
            return null;
        }
        return preferencesService.resolveTemplateFromConfig(adminConfig, path, defaultValue);
    }

    private boolean hasThreadSystemPromptOverride(ChatCompletionRequest request, String tenantId) {
        if (request.auxiliaryFields() == null) {
            return false;
        }
        String chatId = request.auxiliaryFields().get("chat_id");
        if (chatId == null || chatId.isBlank()) {
            return false;
        }
        try {
            Optional<ChatThread> thread = threadRepository.findByIdAndTenantId(chatId, tenantId);
            if (thread.isPresent()) {
                String override = thread.get().getSystemPromptOverride();
                return override != null && !override.isBlank();
            }
        } catch (Exception e) {
            log.warn("Failed to check thread system prompt override for chat_id={}", chatId, e);
        }
        return false;
    }

    private Optional<UserPreferences> loadPreferences(String tenantId, String userId) {
        try {
            return preferencesService.getPreferences(tenantId, userId);
        } catch (Exception e) {
            log.warn("Failed to load user preferences for userId={}", userId, e);
            return Optional.empty();
        }
    }

    private String resolveTenantId() {
        try {
            return TenantContext.require();
        } catch (Exception e) {
            log.warn("No tenant context available for user preferences pipeline stage");
            return null;
        }
    }

    static String resolveLanguageName(String tag) {
        if (tag == null || tag.isBlank()) {
            return tag;
        }
        try {
            Locale locale = Locale.forLanguageTag(tag);
            String displayName = locale.getDisplayLanguage(Locale.ENGLISH);
            if (!displayName.isBlank() && !displayName.equals(tag)) {
                return displayName;
            }
        } catch (Exception ignored) {
        }
        return tag;
    }
}
