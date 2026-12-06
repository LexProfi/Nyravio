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
 * Unified server-side policy for all memory operations (§5a).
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

    private final MemoryModuleConfigResolver configResolver;
    private final ThreadRepository threadRepository;

    public MemoryOperationPolicy(MemoryModuleConfigResolver configResolver,
                                  ThreadRepository threadRepository) {
        this.configResolver = configResolver;
        this.threadRepository = threadRepository;
    }

    public record PolicyResult(boolean allowed, String reason) {
        public static final PolicyResult OK = new PolicyResult(true, null);
    }

    // ── Automatic operations (tool-dispatched) ─────────────────────────

    /**
     * Gate for tool-dispatched extraction (auto-remember, auto-forget).
     * Requires ACTIVE + toolExposureEnabled + per-conversation toggle.
     */
    public PolicyResult checkAutoExtraction(String tenantId, String conversationId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);

        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return deny(config, "auto-extraction");
        }
        if (!config.toolExposureEnabled()) {
            return new PolicyResult(false, "Memory tools are currently disabled");
        }

        return checkConversationToggle(conversationId, tenantId);
    }

    /**
     * Gate for automatic recall (context injection).
     * Requires ACTIVE + autoInjectionEnabled. When conversationId is provided,
     * also checks the per-conversation toggle — a read error blocks BOTH
     * extraction AND recall for that conversation.
     */
    public PolicyResult checkAutoRecall(String tenantId, String conversationId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);

        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return deny(config, "auto-recall");
        }
        if (!config.autoInjectionEnabled()) {
            return new PolicyResult(false, "Memory auto-injection is disabled");
        }

        return checkConversationToggle(conversationId, tenantId);
    }

    // ── Manual operations (management UI / API) ────────────────────────

    /**
     * Gate for user-initiated fact creation. Denied when SUSPENDED (would
     * record personal data without verified safety config) or DISABLED.
     */
    public PolicyResult checkManualCreate(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return deny(config, "manual create");
        }
        return PolicyResult.OK;
    }

    /**
     * Gate for user-initiated edit. Allowed when SUSPENDED (user managing
     * their own existing data).
     */
    public PolicyResult checkManualEdit(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() == MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    /**
     * Gate for user-initiated forget. Allowed when SUSPENDED (user managing
     * their own existing data).
     */
    public PolicyResult checkManualForget(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() == MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    /**
     * Gate for listing and viewing facts. Allowed when SUSPENDED.
     */
    public PolicyResult checkListView(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() == MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    /**
     * Gate for export. Allowed when SUSPENDED (user accessing own data).
     */
    public PolicyResult checkExport(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() == MemoryModuleConfig.ConfigState.EXPLICITLY_DISABLED) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    /**
     * Gate for import. Denied when SUSPENDED (would add new personal data
     * without verified safety config).
     */
    public PolicyResult checkImport(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (config.configState() != MemoryModuleConfig.ConfigState.ACTIVE) {
            return deny(config, "import");
        }
        return PolicyResult.OK;
    }

    // ── Legacy compatibility ───────────────────────────────────────────

    /**
     * @deprecated Use specific check methods instead.
     */
    @Deprecated
    public PolicyResult checkRecallPermission(String tenantId) {
        return checkAutoRecall(tenantId, null);
    }

    /**
     * @deprecated Use specific check methods instead.
     */
    @Deprecated
    public PolicyResult checkToolOperation(String tenantId, String conversationId) {
        return checkAutoExtraction(tenantId, conversationId);
    }

    /**
     * @deprecated Use {@link #checkManualEdit}, {@link #checkManualForget}, etc.
     */
    @Deprecated
    public PolicyResult checkManualOperation(String tenantId) {
        return checkManualEdit(tenantId);
    }

    /**
     * @deprecated Use {@link #checkImport}.
     */
    @Deprecated
    public PolicyResult checkImportPermission(String tenantId) {
        return checkImport(tenantId);
    }

    /**
     * @deprecated Use {@link #checkExport}.
     */
    @Deprecated
    public PolicyResult checkExportPermission(String tenantId) {
        return checkExport(tenantId);
    }

    // ── Internal ───────────────────────────────────────────────────────

    private PolicyResult checkConversationToggle(String conversationId,
                                                  String tenantId) {
        if (conversationId == null || conversationId.isBlank()) {
            return PolicyResult.OK;
        }
        try {
            return threadRepository.findByIdAndTenantId(conversationId, tenantId)
                    .map(thread -> thread.isMemoryExtractionEnabled()
                            ? PolicyResult.OK
                            : new PolicyResult(false,
                                    "Memory extraction is disabled for this conversation"))
                    .orElse(new PolicyResult(false,
                            "Memory extraction is disabled for this conversation"));
        } catch (Exception e) {
            log.warn("Failed to check memory extraction toggle for thread={}, "
                    + "suspending extraction and recall (fail-closed): {}",
                    conversationId, e.getMessage());
            return new PolicyResult(false,
                    "Memory extraction is disabled for this conversation");
        }
    }

    private static PolicyResult deny(MemoryModuleConfig config, String operation) {
        if (config.configState() == MemoryModuleConfig.ConfigState.SUSPENDED) {
            return new PolicyResult(false,
                    "Memory module is suspended due to configuration issue");
        }
        return new PolicyResult(false, "Memory module is disabled");
    }
}
