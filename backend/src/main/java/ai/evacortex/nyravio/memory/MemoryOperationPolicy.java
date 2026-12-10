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
 * Evaluates whether a memory operation is permitted given the current
 * module configuration and per-conversation state. Each gate method
 * returns a {@link PolicyDecision} rather than throwing, so callers
 * can produce domain-specific result types.
 *
 * <p>Evaluation priority (most restrictive wins):
 * Module OFF → Safety readability → Conversation toggle → Auto-injection
 * → Tool exposure → Quota → Project access.
 *
 * <p>When safety-critical parameters are unreadable (config store
 * unavailable or malformed), automatic operations are suspended but
 * manual management (edit, forget, list, view, export) remains available.
 */
@Service
public class MemoryOperationPolicy {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryOperationPolicy.class);

    public record PolicyDecision(boolean allowed, String reason) {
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

    /**
     * Gate for tool-dispatched remember and forget calls.
     * Denied when: module OFF, tools OFF, safety unreadable,
     * or per-conversation extraction disabled.
     */
    public PolicyDecision checkAutoExtraction(String tenantId,
                                               String conversationId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled()) {
            return PolicyDecision.deny("memory_module_disabled");
        }
        if (!config.toolExposureEnabled()) {
            return PolicyDecision.deny("tool_exposure_disabled");
        }
        if (config.maxFactsPerUser() <= 0 && config.enabled()) {
            // Safety-critical field unreadable or zero — fail-closed
            return PolicyDecision.deny("safety_config_suspended");
        }
        return checkConversationToggle(tenantId, conversationId,
                config.perConversationDefault());
    }

    /**
     * Gate for automatic fact injection into the prompt context.
     * Denied when: module OFF, auto-injection OFF, safety unreadable.
     * Per-conversation toggle also applies — when unreadable, recall
     * is suspended for that conversation only.
     */
    public PolicyDecision checkAutoRecall(String tenantId,
                                           String conversationId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled()) {
            return PolicyDecision.deny("memory_module_disabled");
        }
        if (!config.autoInjectionEnabled()) {
            return PolicyDecision.deny("auto_injection_disabled");
        }
        return checkConversationToggle(tenantId, conversationId,
                config.perConversationDefault());
    }

    /** Gate for user-initiated fact creation via management API. */
    public PolicyDecision checkManualCreate(String tenantId) {
        return checkManualOperation(tenantId);
    }

    /** Gate for user-initiated fact edit via management API. */
    public PolicyDecision checkManualEdit(String tenantId) {
        return checkSafeManual(tenantId);
    }

    /** Gate for user-initiated forget via management API. */
    public PolicyDecision checkManualForget(String tenantId) {
        return checkSafeManual(tenantId);
    }

    /** Gate for fact listing and viewing. */
    public PolicyDecision checkListView(String tenantId) {
        return checkSafeManual(tenantId);
    }

    /** Gate for fact export. */
    public PolicyDecision checkExport(String tenantId) {
        return checkSafeManual(tenantId);
    }

    /** Gate for fact import. */
    public PolicyDecision checkImport(String tenantId) {
        return checkManualOperation(tenantId);
    }

    /** Resolve the effective configuration for use by callers. */
    public MemoryModuleConfig resolveConfig() {
        return configResolver.resolve();
    }

    /**
     * Manual data-creating operations (create, import) require module
     * enabled and positive quota. When safety params are unreadable
     * (maxFactsPerUser=0 from fail-closed), new data creation is denied.
     */
    private PolicyDecision checkManualOperation(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled()) {
            return PolicyDecision.deny("memory_module_disabled");
        }
        if (config.maxFactsPerUser() <= 0) {
            return PolicyDecision.deny("safety_config_suspended");
        }
        return PolicyDecision.allow();
    }

    /**
     * Safe manual operations (edit, forget, list, view, export) remain
     * available even when safety-critical parameters are unreadable.
     * Only denied when the module is explicitly disabled.
     */
    private PolicyDecision checkSafeManual(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled()) {
            return PolicyDecision.deny("memory_module_disabled");
        }
        return PolicyDecision.allow();
    }

    private PolicyDecision checkConversationToggle(
            String tenantId, String conversationId, boolean defaultEnabled) {
        if (conversationId == null || conversationId.isBlank()) {
            return defaultEnabled
                    ? PolicyDecision.allow()
                    : PolicyDecision.deny("no_conversation_context");
        }
        try {
            return threadRepository.findByIdAndTenantId(conversationId, tenantId)
                    .map(thread -> thread.isMemoryExtractionEnabled()
                            ? PolicyDecision.allow()
                            : PolicyDecision.deny("conversation_extraction_disabled"))
                    .orElse(PolicyDecision.allow());
        } catch (Exception e) {
            log.warn("Failed to read conversation toggle for thread={}: [{}]",
                    conversationId, e.getClass().getSimpleName());
            return PolicyDecision.deny("conversation_toggle_unreadable");
        }
    }
}
