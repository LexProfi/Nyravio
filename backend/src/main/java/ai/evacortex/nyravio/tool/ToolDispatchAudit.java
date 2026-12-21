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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Best-effort audit records for both dispatch outcomes and server-specific events. */
final class ToolDispatchAudit {
    private static final Logger log = LoggerFactory.getLogger(ToolDispatchAudit.class);

    private final AuditService auditService;
    private final ExternalToolDispatchPort toolPort;

    ToolDispatchAudit(AuditService auditService, ExternalToolDispatchPort toolPort) {
        this.auditService = auditService;
        this.toolPort = toolPort;
    }

    void lifecycle(ToolDispatchContext context, AccumulatedToolCall call, AuditAction action) {
        try {
            AuditResourceType type = toolPort.isPersonalTool(call.name())
                    ? AuditResourceType.PERSONAL_TOOL_SERVER : AuditResourceType.TOOL;
            record(context, call.name(), action, type, null);
        } catch (Exception e) {
            log.warn("Failed to audit tool lifecycle event {}", action);
        }
    }

    void personal(ToolDispatchContext context, String name, String server, AuditAction action) {
        try {
            record(context, name, action, AuditResourceType.PERSONAL_TOOL_SERVER,
                    "{\"server\":\"" + escapeJson(server) + "\",\"source\":\"personal\"}");
        } catch (Exception e) {
            log.warn("Failed to audit personal tool call");
        }
    }

    void external(ToolDispatchContext context, String name, String server) {
        try {
            record(context, name, AuditAction.EXTERNAL_TOOL_CALLED, AuditResourceType.TOOL_SERVER,
                    "{\"server\":\"" + escapeJson(server) + "\"}");
        } catch (Exception e) {
            log.warn("Failed to audit external tool call");
        }
    }

    private void record(ToolDispatchContext context, String name, AuditAction action,
                        AuditResourceType type, String details) {
        auditService.record(AuditEntry.builder(context.tenantId(), action, type)
                .actorId(context.userId()).resourceId(name).details(details).build());
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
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
                        sb.append(String.format(
                                Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
