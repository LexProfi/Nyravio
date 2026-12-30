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
package ai.evacortex.nyravio.llm;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import tools.jackson.databind.JsonNode;

public interface ExternalToolDispatchPort {

    boolean isPersonalTool(String toolName);

    String extractPersonalServerName(String serverPrefix);

    PolicyDecision evaluateSharedPolicy(String tenantId, String userId,
                                        String serverPrefix);

    Optional<String> sharedFingerprint(String tenantId, String userId,
                                       String serverPrefix);

    Optional<String> personalFingerprint(String tenantId, String userId,
                                         String personalServerName);

    TrustDecision evaluateTrust(String tenantId, String userId,
                                String conversationId, String toolName,
                                String fingerprint);

    boolean isBlanketApprovalRequired();

    PendingApproval requestApproval(ToolApprovalInfo request);

    void cancelApproval(String approvalId);

    Optional<ToolClient> resolveSharedClient(String tenantId, String userId,
                                             String serverPrefix);

    Optional<ToolClient> resolvePersonalClient(String tenantId, String userId,
                                               String personalServerName);

    void evictSharedClient(String tenantId, String serverPrefix);

    void evictPersonalClient(String tenantId, String userId,
                             String personalServerName);

    enum PolicyDecision { ALLOW, DENY, REQUIRE_APPROVAL }

    enum TrustDecision { ASK, SESSION, ALWAYS }

    enum ApprovalOutcome {
        APPROVED, REJECTED, EXPIRED, CANCELLED;

        public String message() {
            return switch (this) {
                case REJECTED -> "Tool execution was rejected by user";
                case EXPIRED -> "Tool approval expired";
                case APPROVED, CANCELLED -> "Tool execution was cancelled";
            };
        }
    }

    record PendingApproval(String approvalId,
                           CompletableFuture<ApprovalOutcome> future,
                           java.time.Instant expiresAt, String trustCeiling) {
        public PendingApproval(String id, CompletableFuture<ApprovalOutcome> future) {
            this(id, future, null, "ASK");
        }
    }

    interface ToolClient {
        CompletableFuture<RichToolOutput> callTool(String localName,
                                                   JsonNode arguments,
                                                   ExecutionControl control);

        CompletableFuture<RichToolOutput> callTool(String localName,
                                                   JsonNode arguments);
    }
}
