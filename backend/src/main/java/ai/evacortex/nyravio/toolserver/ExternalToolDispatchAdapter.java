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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolApprovalInfo;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class ExternalToolDispatchAdapter implements ExternalToolDispatchPort {

    private final ExternalToolRegistry externalToolRegistry;
    private final PersonalToolRegistry personalToolRegistry;
    private final ToolTrustService trustService;
    private final ToolApprovalService approvalService;
    private final PersonalToolServerConfigService configService;
    private final SharedToolPolicy sharedToolPolicy;

    public ExternalToolDispatchAdapter(
            ExternalToolRegistry externalToolRegistry,
            PersonalToolRegistry personalToolRegistry,
            ToolTrustService trustService,
            ToolApprovalService approvalService,
            PersonalToolServerConfigService configService,
            SharedToolPolicy sharedToolPolicy) {
        this.externalToolRegistry = externalToolRegistry;
        this.personalToolRegistry = personalToolRegistry;
        this.trustService = trustService;
        this.approvalService = approvalService;
        this.configService = configService;
        this.sharedToolPolicy = sharedToolPolicy;
    }


    @Override
    public boolean isPersonalTool(String toolName) {
        return PersonalToolRegistry.isPersonalTool(toolName);
    }

    @Override
    public String extractPersonalServerName(String serverPrefix) {
        return PersonalToolRegistry.extractServerName(serverPrefix);
    }


    @Override
    public PolicyDecision evaluateSharedPolicy(String tenantId, String userId,
                                               String serverPrefix) {
        SharedToolPolicy.Decision decision =
                sharedToolPolicy.decide(tenantId, userId, serverPrefix);
        return switch (decision) {
            case ALLOW -> PolicyDecision.ALLOW;
            case DENY -> PolicyDecision.DENY;
            case REQUIRE_APPROVAL -> PolicyDecision.REQUIRE_APPROVAL;
        };
    }

    @Override
    public Optional<String> sharedFingerprint(String tenantId, String userId,
                                              String serverPrefix) {
        return sharedToolPolicy.fingerprint(tenantId, userId, serverPrefix);
    }

    @Override
    public Optional<String> personalFingerprint(String tenantId, String userId,
                                                String personalServerName) {
        if (!configService.isEnabled()) return Optional.empty();
        return personalToolRegistry.fingerprint(tenantId, userId,
                personalServerName);
    }

    @Override
    public TrustDecision evaluateTrust(String tenantId, String userId,
                                       String conversationId, String toolName,
                                       String fingerprint) {
        TrustLevel level = trustService.getEffectiveTrust(
                tenantId, userId, conversationId, toolName, fingerprint);
        return switch (level) {
            case ASK -> TrustDecision.ASK;
            case SESSION -> TrustDecision.SESSION;
            case ALWAYS -> TrustDecision.ALWAYS;
        };
    }

    @Override
    public boolean isBlanketApprovalRequired() {
        return configService.isBlanketApprovalRequired();
    }


    @Override
    public PendingApproval requestApproval(ToolApprovalInfo info) {
        ApprovalRequest request = new ApprovalRequest(
                info.approvalId(), info.conversationId(),
                info.tenantId(), info.userId(),
                info.qualifiedToolName(), info.toolDescription(),
                info.arguments(), info.serverDisplayName(),
                info.personal(), info.connectionFingerprint());
        ToolApprovalService.PendingApprovalHandle handle =
                approvalService.requestApproval(request, info.expiresAt());
        CompletableFuture<ApprovalOutcome> future =
                handle.future().thenApply(decision -> switch (decision) {
                    case APPROVED -> ApprovalOutcome.APPROVED;
                    case REJECTED -> ApprovalOutcome.REJECTED;
                    case EXPIRED -> ApprovalOutcome.EXPIRED;
                    case CANCELLED -> ApprovalOutcome.CANCELLED;
                });
        return new PendingApproval(handle.approvalId(), future, handle.expiresAt(),
                info.personal() ? trustService.ceiling().name() : "ASK");
    }

    @Override
    public void cancelApproval(String approvalId) {
        approvalService.cancelApproval(approvalId);
    }


    @Override
    public Optional<ToolClient> resolveSharedClient(String tenantId,
                                                    String userId,
                                                    String serverPrefix) {
        return externalToolRegistry
                .resolveClient(tenantId, userId, serverPrefix)
                .map(McpToolClientAdapter::new);
    }

    @Override
    public Optional<ToolClient> resolvePersonalClient(String tenantId,
                                                      String userId,
                                                      String personalServerName) {
        return personalToolRegistry
                .resolveClient(tenantId, userId, personalServerName)
                .map(McpToolClientAdapter::new);
    }

    @Override
    public void evictSharedClient(String tenantId, String serverPrefix) {
        externalToolRegistry.evict(tenantId, serverPrefix);
    }

    @Override
    public void evictPersonalClient(String tenantId, String userId,
                                    String personalServerName) {
        personalToolRegistry.evict(tenantId, userId, personalServerName);
    }


    private static final class McpToolClientAdapter implements ToolClient {

        private final McpClient client;

        McpToolClientAdapter(McpClient client) {
            this.client = client;
        }

        @Override
        public CompletableFuture<RichToolOutput> callTool(
                String localName, JsonNode arguments,
                ExecutionControl control) {
            return client.callTool(localName, arguments, control)
                    .thenApply(McpToolClientAdapter::toRichOutput);
        }

        @Override
        public CompletableFuture<RichToolOutput> callTool(
                String localName, JsonNode arguments) {
            return client.callTool(localName, arguments)
                    .thenApply(McpToolClientAdapter::toRichOutput);
        }

        static RichToolOutput toRichOutput(McpJsonRpc.ToolCallResult result) {
            List<RichToolContent> content = result.content() == null ? null
                    : result.content().stream()
                            .map(c -> new RichToolContent(
                                    c.type(), c.text(), c.raw()))
                            .toList();
            return new RichToolOutput(content, result.isError(),
                    result.structuredContent(), result.resultType());
        }
    }
}
