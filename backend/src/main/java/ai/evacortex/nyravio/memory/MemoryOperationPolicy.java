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
 * Unified server-side policy for memory tool operations.
 * Checks tenant config, tool exposure, and per-chat extraction toggle.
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

    public PolicyResult checkRecallPermission(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (!config.enabled()) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        if (!config.autoInjectionEnabled()) {
            return new PolicyResult(false, "Memory auto-injection is disabled");
        }
        return PolicyResult.OK;
    }

    public PolicyResult checkManualOperation(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (!config.enabled()) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    public PolicyResult checkImportPermission(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (!config.enabled()) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    public PolicyResult checkExportPermission(String tenantId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);
        if (!config.enabled()) {
            return new PolicyResult(false, "Memory module is disabled");
        }
        return PolicyResult.OK;
    }

    public PolicyResult checkToolOperation(String tenantId, String conversationId) {
        MemoryModuleConfig config = configResolver.resolve(tenantId);

        if (!config.enabled()) {
            return new PolicyResult(false, "Memory management is currently disabled");
        }
        if (!config.toolExposureEnabled()) {
            return new PolicyResult(false, "Memory tools are currently disabled");
        }

        if (conversationId != null && !conversationId.isBlank()) {
            if (isExtractionDisabledForThread(conversationId, tenantId)) {
                return new PolicyResult(false,
                        "Memory extraction is disabled for this conversation");
            }
        }

        return PolicyResult.OK;
    }

    private boolean isExtractionDisabledForThread(String chatId, String tenantId) {
        try {
            return threadRepository.findByIdAndTenantId(chatId, tenantId)
                    .map(thread -> !thread.isMemoryExtractionEnabled())
                    .orElse(true);
        } catch (Exception e) {
            log.warn("Failed to check memory extraction toggle for thread={}, "
                    + "disabling extraction (fail-closed): {}",
                    chatId, e.getMessage());
            return true;
        }
    }
}
