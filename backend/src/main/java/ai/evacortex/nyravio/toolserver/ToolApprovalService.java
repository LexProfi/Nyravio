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

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * In-memory approval checkpoint coordinator for personal tool calls.
 *
 * <p>When a personal tool invocation requires user approval, the
 * dispatcher creates a pending approval via {@link #requestApproval}.
 * This returns a {@link CompletableFuture} that blocks until the
 * user submits a decision through the REST endpoint, or until the
 * approval times out (120 seconds).
 *
 * <p>Thread safety: all operations use {@link ConcurrentHashMap}
 * with atomic compute operations. No external synchronization needed.
 */
@Service
public class ToolApprovalService {

    private static final Logger log =
            LoggerFactory.getLogger(ToolApprovalService.class);

    static final long APPROVAL_TIMEOUT_SECONDS = 120;

    private final ToolTrustService trustService;

    private final Map<String, PendingApproval> pending =
            new ConcurrentHashMap<>();

    public ToolApprovalService(ToolTrustService trustService) {
        this.trustService = trustService;
    }

    /**
     * Creates a pending approval checkpoint and returns a future
     * that completes when the user decides.
     *
     * @return the approval ID and a future resolving to the decision
     */
    public PendingApprovalHandle requestApproval(
            ApprovalRequest request) {

        String approvalId = UUID.randomUUID().toString();
        CompletableFuture<ApprovalDecision> future =
                new CompletableFuture<>();

        future.orTimeout(APPROVAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .whenComplete((decision, ex) -> {
                    if (ex != null) {
                        pending.remove(approvalId);
                        log.info("Approval timed out: approvalId={},"
                                + " tool={}",
                                approvalId,
                                request.qualifiedToolName());
                    }
                });

        ApprovalRequest enriched = new ApprovalRequest(
                approvalId,
                request.conversationId(),
                request.tenantId(),
                request.userId(),
                request.qualifiedToolName(),
                request.toolDescription(),
                request.arguments(),
                request.serverDisplayName(),
                request.personal());

        pending.put(approvalId, new PendingApproval(
                future, enriched, Instant.now()));

        log.info("Approval requested: approvalId={}, tool={}, "
                + "user={}", approvalId,
                request.qualifiedToolName(), request.userId());

        return new PendingApprovalHandle(approvalId, future);
    }

    /**
     * Submits a user decision for a pending approval.
     *
     * @throws IllegalArgumentException if approvalId not found
     * @throws IllegalStateException if caller is not the approval owner
     */
    public void submitDecision(String approvalId,
                               ApprovalDecisionRequest decision,
                               String callerUserId) {
        submitDecision(approvalId, decision, callerUserId, null);
    }

    public void submitDecision(String approvalId,
                               ApprovalDecisionRequest decision,
                               String callerUserId,
                               String callerTenantId) {

        PendingApproval approval = pending.get(approvalId);
        if (approval == null) {
            throw new IllegalArgumentException(
                    "Approval not found or already resolved: "
                            + approvalId);
        }

        if (!approval.request().userId().equals(callerUserId)
                || callerTenantId != null
                && !approval.request().tenantId().equals(callerTenantId)) {
            throw new IllegalStateException(
                    "Caller does not own this approval");
        }

        if (!pending.remove(approvalId, approval)) {
            throw new IllegalArgumentException("Approval already resolved: " + approvalId);
        }

        if (decision.decision() == ApprovalDecision.APPROVED
                && approval.request().personal()
                && decision.trustLevelGrant() != null) {

            TrustLevel grant = decision.trustLevelGrant();
            String conversationId =
                    approval.request().conversationId();
            String toolName =
                    approval.request().qualifiedToolName();
            String tenantId = approval.request().tenantId();
            String userId = approval.request().userId();

            if (grant == TrustLevel.SESSION) {
                trustService.grantSessionTrust(
                        conversationId, toolName);
            } else if (grant == TrustLevel.ALWAYS) {
                trustService.grantPersistentTrust(
                        tenantId, userId, toolName, grant);
                trustService.grantSessionTrust(
                        conversationId, toolName);
            }
        }

        approval.future().complete(decision.decision());

        log.info("Approval decision submitted: approvalId={}, "
                + "decision={}, trustGrant={}",
                approvalId, decision.decision(),
                decision.trustLevelGrant());
    }

    /** Cancels an approval when the execution owning it terminates. */
    public void cancelApproval(String approvalId) {
        PendingApproval approval = pending.remove(approvalId);
        if (approval != null) {
            approval.future().complete(ApprovalDecision.CANCELLED);
        }
    }

    /**
     * Cancels all pending approvals for a conversation.
     */
    public void cancelAllForConversation(String conversationId) {
        pending.entrySet().removeIf(entry -> {
            PendingApproval approval = entry.getValue();
            if (conversationId.equals(
                    approval.request().conversationId())) {
                approval.future().complete(
                        ApprovalDecision.CANCELLED);
                return true;
            }
            return false;
        });
    }

    /**
     * Returns the pending approval for inspection (e.g., validation).
     */
    public PendingApproval getPending(String approvalId) {
        return pending.get(approvalId);
    }

    /**
     * Scheduled cleanup: auto-deny approvals that somehow survived
     * past the timeout (belt-and-suspenders alongside orTimeout).
     */
    @Scheduled(fixedDelay = 60_000)
    void cleanupExpired() {
        Instant cutoff = Instant.now().minusSeconds(
                APPROVAL_TIMEOUT_SECONDS + 30);
        pending.entrySet().removeIf(entry -> {
            PendingApproval approval = entry.getValue();
            if (approval.createdAt().isBefore(cutoff)) {
                approval.future().complete(
                        ApprovalDecision.REJECTED);
                log.info("Expired approval cleaned up: "
                        + "approvalId={}", entry.getKey());
                return true;
            }
            return false;
        });
    }

    public record PendingApproval(
            CompletableFuture<ApprovalDecision> future,
            ApprovalRequest request,
            Instant createdAt) {}

    public record PendingApprovalHandle(
            String approvalId,
            CompletableFuture<ApprovalDecision> future) {}
}
