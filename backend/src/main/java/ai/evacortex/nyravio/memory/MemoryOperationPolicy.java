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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.chat.ThreadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Unified server-side policy for all memory operations.
 *
 * <p>Implements the full effective permission matrix, distinguishing three
 * configuration states: ACTIVE, EXPLICITLY_DISABLED, and SUSPENDED.
 *
 * <p>SUSPENDED state (safety-critical config unreadable or malformed) blocks
 * automatic operations and new data creation, but preserves user access to
 * manage existing data (edit, forget, list, view, export).
 */
@Service
public class MemoryOperationPolicy {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryOperationPolicy.class);

    /** A recall decision carries the configuration read for this check only. */
    public record PolicyDecision(boolean allowed, String reason, MemoryModuleConfig recallConfig) {
        public PolicyDecision(boolean allowed, String reason) {
            this(allowed, reason, null);
        }

        public MemoryModuleConfig configOr(java.util.function.Supplier<MemoryModuleConfig> lookup) {
            return recallConfig == null ? lookup.get() : recallConfig;
        }

        public static PolicyDecision allow() {
            return new PolicyDecision(true, null);
        }

        public static PolicyDecision deny(String reason) {
            return new PolicyDecision(false, reason);
        }
    }

    private final MemoryModuleConfigResolver configResolver;
    private final ThreadRepository threadRepository;

    public MemoryOperationPolicy(MemoryModuleConfigResolver configResolver,
                                  ThreadRepository threadRepository) {
        this.configResolver = configResolver;
        this.threadRepository = threadRepository;
    }

    // ── Automatic operations (tool-dispatched) ─────────────────────────

    /**
     * Gate for tool-dispatched extraction (auto-remember, auto-forget).
     * Requires ACTIVE + toolExposureEnabled + per-conversation toggle ENABLED.
     * Blocked when toggle is explicitly OFF or unreadable (fail-closed).
     */
    public PolicyDecision checkAutoExtraction(String tenantId,
                                               String conversationId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return denyByState(config);
        }
        if (!config.toolExposureEnabled()) {
            return PolicyDecision.deny("Memory tools are currently disabled");
        }

        ConversationToggleState toggle =
                readConversationToggle(conversationId, tenantId);
        if (toggle != ConversationToggleState.ENABLED) {
            return PolicyDecision.deny(
                    "Memory extraction is disabled for this conversation");
        }
        return PolicyDecision.allow();
    }

    /**
     * Gate for automatic recall (context injection).
     * Requires ACTIVE + autoInjectionEnabled.
     * Per §5a: extraction explicitly OFF does NOT block recall.
     * Unreadable conversation toggle blocks both extraction and recall.
     */
    public PolicyDecision checkAutoRecall(String tenantId,
                                           String conversationId) {
        var config = configResolver.resolve();
        if (config.enabled() && !config.autoInjectionEnabled()) {
            return PolicyDecision.deny("Memory auto-injection is disabled");
        }
        return recall(tenantId, conversationId, config);
    }

    public PolicyDecision checkToolRecall(String tenantId, String conversationId) {
        var config = configResolver.resolve();
        return config.toolExposureEnabled() ? recall(tenantId, conversationId, config)
                : PolicyDecision.deny("Memory tools are currently disabled");
    }

    private PolicyDecision recall(String tenantId, String conversationId, MemoryModuleConfig config) {
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return denyByState(config);
        }

        ConversationToggleState toggle =
                readConversationToggle(conversationId, tenantId);
        if (toggle == ConversationToggleState.UNREADABLE) {
            return PolicyDecision.deny(
                    "Memory suspended for this conversation "
                    + "(conversation toggle unreadable)");
        }
        // ENABLED or EXPLICITLY_DISABLED — recall is permitted in both cases
        return new PolicyDecision(true, null, config);
    }

    // ── Manual operations (management UI / API) ────────────────────────

    /**
     * Gate for user-initiated fact creation. Denied when SUSPENDED (would
     * record personal data without verified safety config) or DISABLED.
     */
    public PolicyDecision checkManualCreate(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return denyByState(config);
        }
        return PolicyDecision.allow();
    }

    /**
     * Gate for user-initiated edit. Allowed when SUSPENDED (user managing
     * their own existing data).
     */
    public PolicyDecision checkManualEdit(String tenantId) {
        return checkSafeManual();
    }

    /**
     * Gate for user-initiated forget. Allowed when SUSPENDED (user managing
     * their own existing data).
     */
    public PolicyDecision checkManualForget(String tenantId) {
        return checkSafeManual();
    }

    /** Gate for listing and viewing facts. Allowed when SUSPENDED. */
    public PolicyDecision checkListView(String tenantId) {
        return checkSafeManual();
    }

    /** Gate for export. Allowed when SUSPENDED (user accessing own data). */
    public PolicyDecision checkExport(String tenantId) {
        return checkSafeManual();
    }

    /**
     * Gate for import. Denied when SUSPENDED (would add new personal data
     * without verified safety config).
     */
    public PolicyDecision checkImport(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return denyByState(config);
        }
        return PolicyDecision.allow();
    }

    /** Resolve the effective configuration for use by callers. */
    public MemoryModuleConfig resolveConfig() {
        return configResolver.resolve();
    }

    // ── Internal ───────────────────────────────────────────────────────

    enum ConversationToggleState {
        ENABLED,
        EXPLICITLY_DISABLED,
        UNREADABLE
    }

    /**
     * Safe manual operations (edit, forget, list, view, export) remain
     * available even when SUSPENDED. Only denied when EXPLICITLY_DISABLED.
     */
    private PolicyDecision checkSafeManual() {
        MemoryModuleConfig config = configResolver.resolve();
        if (config.configState()
                == MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED) {
            return PolicyDecision.deny("Memory module is disabled");
        }
        return PolicyDecision.allow();
    }

    /**
     * Reads the per-conversation extraction toggle, distinguishing three
     * outcomes:
     * - ENABLED: extraction is on for this conversation.
     * - EXPLICITLY_DISABLED: user turned off extraction (recall still OK).
     * - UNREADABLE: toggle cannot be read (both extraction and recall blocked).
     *
     * <p>Null or blank conversationId is treated as UNREADABLE (fail-closed):
     * automatic operations require a verifiable conversation context.
     */
    ConversationToggleState readConversationToggle(String conversationId,
                                                    String tenantId) {
        if (conversationId == null || conversationId.isBlank()) {
            return ConversationToggleState.UNREADABLE;
        }
        try {
            return threadRepository.findByIdAndTenantId(conversationId, tenantId)
                    .map(thread -> thread.isMemoryExtractionEnabled()
                            ? ConversationToggleState.ENABLED
                            : ConversationToggleState.EXPLICITLY_DISABLED)
                    .orElse(ConversationToggleState.UNREADABLE);
        } catch (Exception e) {
            log.warn("Failed to read memory extraction toggle for thread={}, "
                    + "suspending extraction and recall (fail-closed): {}",
                    conversationId, e.getMessage());
            return ConversationToggleState.UNREADABLE;
        }
    }

    private static PolicyDecision denyByState(MemoryModuleConfig config) {
        if (config.configState()
                == MemoryModuleConfig.ConfigState.SUSPENDED) {
            return PolicyDecision.deny(
                    "Memory module is suspended due to configuration issue");
        }
        return PolicyDecision.deny("Memory module is disabled");
    }
}
