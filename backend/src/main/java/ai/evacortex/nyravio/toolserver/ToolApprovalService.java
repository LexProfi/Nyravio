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
import ai.evacortex.nyravio.agent.AgentTaskRepository;
import ai.evacortex.nyravio.agent.TaskState;
import ai.evacortex.nyravio.llm.ToolNameRouter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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

    /** @deprecated use {@link ToolApprovalProperties#approvalTimeoutSeconds()} */
    static final long APPROVAL_TIMEOUT_SECONDS = 120;

    private final ToolTrustService trustService;
    private final DurableToolApprovals durable;
    private final PersonalToolRegistry personalRegistry;
    private final SharedToolPolicy sharedToolPolicy;
    private final ToolApprovalProperties approvalProperties;
    private final AgentTaskRepository agentTaskRepository;

    private final Map<String, PendingApproval> pending =
            new ConcurrentHashMap<>();
    private final AtomicInteger pendingCount = new AtomicInteger();

    @Autowired
    public ToolApprovalService(ToolTrustService trustService,
                               DurableToolApprovals durable,
                               PersonalToolRegistry personalRegistry,
                               SharedToolPolicy sharedToolPolicy,
                               ToolApprovalProperties approvalProperties,
                               AgentTaskRepository agentTaskRepository) {
        this.trustService = trustService;
        this.durable = durable;
        this.personalRegistry = personalRegistry;
        this.sharedToolPolicy = sharedToolPolicy;
        this.approvalProperties = approvalProperties;
        this.agentTaskRepository = agentTaskRepository;
    }

    public ToolApprovalService(ToolTrustService trustService,
                               DurableToolApprovals durable,
                               PersonalToolRegistry personalRegistry,
                               SharedToolPolicy sharedToolPolicy) {
        this(trustService, durable, personalRegistry, sharedToolPolicy, null, null);
    }

    public ToolApprovalService(ToolTrustService trustService,
                               DurableToolApprovals durable,
                               PersonalToolRegistry personalRegistry) {
        this(trustService, durable, personalRegistry, null, null, null);
    }

    public ToolApprovalService(ToolTrustService trustService,
                               DurableToolApprovals durable) {
        this(trustService, durable, null, null, null, null);
    }

    public ToolApprovalService(ToolTrustService trustService) {
        this(trustService, null, null, null, null, null);
    }

    private long timeoutSeconds() {
        return approvalProperties != null
                ? approvalProperties.approvalTimeoutSeconds()
                : APPROVAL_TIMEOUT_SECONDS;
    }

    private int maxPending() {
        return approvalProperties != null
                ? approvalProperties.maxPendingApprovals()
                : 10_000;
    }

    /**
     * MCP-01: On startup, rebuild the in-memory pending map from the
     * durable store. Auto-cancel approvals whose agent task (identified
     * by conversationId → threadId) is already in a terminal state.
     */
    @EventListener(ApplicationReadyEvent.class)
    void rebuildFromDurableStore() {
        if (durable == null) {
            return;
        }
        try {
            List<DurableToolApprovals.Row> rows = durable.findAllPending();
            if (rows.isEmpty()) {
                log.info("Approval startup rebuild: no pending approvals in durable store");
                return;
            }

            // Collect conversation IDs to cross-reference terminal agent tasks
            Set<String> conversationIds = rows.stream()
                    .map(DurableToolApprovals.Row::conversation)
                    .filter(c -> c != null && !c.isBlank())
                    .collect(Collectors.toSet());
            Set<String> terminalConversations = Set.of();
            if (agentTaskRepository != null && !conversationIds.isEmpty()) {
                terminalConversations = agentTaskRepository
                        .findLatestByThreadIdIn(conversationIds).stream()
                        .filter(t -> t.getState().isTerminal())
                        .map(t -> t.getThreadId())
                        .collect(Collectors.toSet());
            }

            int rebuilt = 0;
            int cancelled = 0;
            for (DurableToolApprovals.Row row : rows) {
                // Auto-cancel approvals for terminal agent tasks
                if (row.conversation() != null
                        && terminalConversations.contains(row.conversation())) {
                    durable.cancel(row.id());
                    cancelled++;
                    continue;
                }

                // Rebuild in-memory entry
                CompletableFuture<ApprovalDecision> future = new CompletableFuture<>();
                future.orTimeout(
                        Math.max(1, java.time.Duration.between(
                                Instant.now(), row.expires()).getSeconds()),
                        TimeUnit.SECONDS)
                        .whenComplete((decision, ex) -> {
                            if (ex != null) {
                                if (pending.remove(row.id()) != null) {
                                    pendingCount.decrementAndGet();
                                }
                            }
                        });

                ApprovalRequest request = new ApprovalRequest(
                        row.id(), row.conversation(), row.tenant(),
                        row.user(), row.tool(), null, null, null,
                        row.personal(), row.connectionFingerprint());
                pending.put(row.id(), new PendingApproval(
                        future, request, Instant.now()));
                pendingCount.incrementAndGet();
                rebuilt++;
            }

            log.info("Approval startup rebuild complete: {} rebuilt, {} auto-cancelled",
                    rebuilt, cancelled);
        } catch (Exception e) {
            log.error("Failed to rebuild approvals from durable store on startup", e);
        }
    }

    /**
     * Creates a pending approval checkpoint and returns a future
     * that completes when the user decides.
     *
     * @return the approval ID and a future resolving to the decision
     */
    public PendingApprovalHandle requestApproval(
            ApprovalRequest request) {

        int maxPending = maxPending();
        int count = pendingCount.incrementAndGet();
        if (count > maxPending) {
            pendingCount.decrementAndGet();
            cleanupExpired();
            count = pendingCount.incrementAndGet();
            if (count > maxPending) {
                pendingCount.decrementAndGet();
                throw new IllegalStateException(
                        "Too many pending approvals — please retry later");
            }
        }

        String approvalId = UUID.randomUUID().toString();
        CompletableFuture<ApprovalDecision> future =
                new CompletableFuture<>();

        if (durable == null) {
            future.orTimeout(timeoutSeconds(), TimeUnit.SECONDS)
                    .whenComplete((decision, ex) -> {
                        if (ex != null) {
                            if (pending.remove(approvalId) != null) {
                                pendingCount.decrementAndGet();
                            }
                        }
                    });
        }

        ApprovalRequest enriched = new ApprovalRequest(
                approvalId,
                request.conversationId(),
                request.tenantId(),
                request.userId(),
                request.qualifiedToolName(),
                request.toolDescription(),
                request.arguments(),
                request.serverDisplayName(),
                request.personal(), request.connectionFingerprint());

        if (durable != null) {
            try {
                durable.create(approvalId, enriched,
                        Instant.now().plusSeconds(timeoutSeconds()));
            } catch (Exception e) {
                pending.remove(approvalId);
                pendingCount.decrementAndGet();
                throw e;
            }
            // Belt-and-suspenders: if the durable layer silently drops the
            // row (purge, partition, etc.) and synchronizeDecisions() never
            // sees a resolved state, the in-memory slot would leak forever.
            // The orTimeout here ensures the future still completes and the
            // whenComplete handler reclaims the slot.
            future.orTimeout(timeoutSeconds(), TimeUnit.SECONDS)
                    .whenComplete((decision, ex) -> {
                        if (ex != null) {
                            if (pending.remove(approvalId) != null) {
                                pendingCount.decrementAndGet();
                            }
                        }
                    });
        }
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
     * @throws IllegalArgumentException if approvalId not found or callerTenantId is null
     * @throws IllegalStateException if caller is not the approval owner
     */
    public void submitDecision(String approvalId,
                               ApprovalDecisionRequest decision,
                               String callerUserId,
                               String callerTenantId) {
        if (callerTenantId == null || callerTenantId.isBlank()) {
            throw new IllegalArgumentException("callerTenantId is required for tenant isolation");
        }
        if (decision == null || decision.decision() == null) {
            throw new IllegalArgumentException("Approval decision is required");
        }

        PendingApproval approval = pending.get(approvalId);
        ApprovalRequest source;
        if (durable != null) {
            // Verify immutable connection identity BEFORE accepting a late
            // approval; an endpoint/credential replacement must not inherit
            // a previous request's trust or execute a newly named tool.
            if (decision.decision() == ApprovalDecision.APPROVED) {
                DurableToolApprovals.Row pendingRow = durable.get(approvalId);
                if (pendingRow != null && pendingRow.personal()
                        && callerUserId.equals(pendingRow.user())
                        && callerTenantId.equals(pendingRow.tenant())) {
                    String prefix = ToolNameRouter.parse(pendingRow.tool()).serverPrefix();
                    String serverName = PersonalToolRegistry.extractServerName(prefix);
                    String current = personalRegistry != null
                            ? personalRegistry.fingerprint(
                                    pendingRow.tenant(), pendingRow.user(), serverName)
                                    .orElse(null)
                            : null;
                    if (pendingRow.connectionFingerprint() == null
                            || !pendingRow.connectionFingerprint().equals(current)) {
                        durable.cancel(approvalId);
                        throw new IllegalStateException(
                                "MCP connection changed; approval was cancelled");
                    }
                }
            }
            if (decision.decision() == ApprovalDecision.APPROVED) {
                DurableToolApprovals.Row pendingRow = durable.get(approvalId);
                if (pendingRow != null && !pendingRow.personal()
                        && pendingRow.connectionFingerprint() != null
                        && callerUserId.equals(pendingRow.user())
                        && callerTenantId.equals(pendingRow.tenant())) {
                    String prefix = ToolNameRouter.parse(
                            pendingRow.tool()).serverPrefix();
                    String current = sharedToolPolicy == null ? null
                            : sharedToolPolicy.fingerprint(
                                    pendingRow.tenant(), pendingRow.user(), prefix)
                                    .orElse(null);
                    if (!pendingRow.connectionFingerprint().equals(current)) {
                        durable.cancel(approvalId);
                        throw new IllegalStateException(
                                "Shared MCP connection changed; approval cancelled");
                    }
                }
            }
            // DB CAS is the only authoritative decision across replicas.
            DurableToolApprovals.Row row = durable.decide(
                    approvalId, callerTenantId, callerUserId, decision.decision());
            source = new ApprovalRequest(
                    row.id(), row.conversation(), row.tenant(), row.user(),
                    row.tool(), null, null, null, row.personal(),
                    row.connectionFingerprint());
            if (pending.remove(approvalId) != null) {
                pendingCount.decrementAndGet();
            }
        } else {
            if (approval == null) {
                throw new IllegalArgumentException(
                        "Approval not found or already resolved: " + approvalId);
            }
            if (!approval.request().userId().equals(callerUserId)
                    || callerTenantId != null
                    && !approval.request().tenantId().equals(callerTenantId)) {
                throw new IllegalStateException("Caller does not own this approval");
            }
            if (!pending.remove(approvalId, approval)) {
                throw new IllegalArgumentException("Approval already resolved: " + approvalId);
            }
            pendingCount.decrementAndGet();
            source = approval.request();
        }

        try {
        if (decision.decision() == ApprovalDecision.APPROVED
                && source.personal()
                && decision.trustLevelGrant() != null) {

            TrustLevel grant = decision.trustLevelGrant();
            String conversationId =
                    source.conversationId();
            String toolName =
                    source.qualifiedToolName();
            String tenantId = source.tenantId();
            String userId = source.userId();

            String fingerprint = source.connectionFingerprint();
            if (grant == TrustLevel.SESSION) {
                // SESSION is a persistent preference to require approval
                // once per conversation. Without this preference, the
                // effective trust resolver always returns ASK and ignores
                // every session grant, including durable grants.
                if (fingerprint == null) {
                    trustService.grantPersistentTrust(
                            tenantId, userId, toolName, TrustLevel.SESSION);
                    trustService.grantSessionTrust(conversationId, toolName);
                } else {
                    trustService.grantPersistentTrust(
                            tenantId, userId, toolName, TrustLevel.SESSION, fingerprint);
                    trustService.grantSessionTrust(tenantId, userId,
                            conversationId, toolName, fingerprint);
                }
            } else if (grant == TrustLevel.ALWAYS) {
                if (fingerprint == null) {
                    trustService.grantPersistentTrust(tenantId, userId, toolName, grant);
                    trustService.grantSessionTrust(conversationId, toolName);
                } else {
                    trustService.grantPersistentTrust(
                            tenantId, userId, toolName, grant, fingerprint);
                    trustService.grantSessionTrust(tenantId, userId,
                            conversationId, toolName, fingerprint);
                }
            }
        }

        } catch (RuntimeException trustStorageFailure) {
            // The approval decision has already been atomically committed.
            // A failed *optional* trust preference must never leave its
            // original invocation blocked or tempt the client to reapprove.
            log.error("Tool trust preference persistence failed after approval "
                    + "(approvalId={})", approvalId);
        }

        if (approval != null) {
            approval.future().complete(decision.decision());
        }

        log.info("Approval decision submitted: approvalId={}, "
                + "decision={}, trustGrant={}",
                approvalId, decision.decision(),
                decision.trustLevelGrant());
    }

    /** Cancels an approval when the execution owning it terminates. */
    public void cancelApproval(String approvalId) {
        if (durable != null) durable.cancel(approvalId);
        PendingApproval approval = pending.remove(approvalId);
        if (approval != null) {
            pendingCount.decrementAndGet();
            approval.future().complete(ApprovalDecision.CANCELLED);
        }
    }

    /**
     * Cancels all pending approvals for a conversation.
     */
    public void cancelAllForConversation(String conversationId) {
        if (conversationId == null) return;
        if (durable != null) {
            for (String id : durable.pendingForConversation(conversationId)) {
                cancelApproval(id);
            }
        }
        pending.entrySet().removeIf(entry -> {
            PendingApproval approval = entry.getValue();
            if (conversationId.equals(
                    approval.request().conversationId())) {
                pendingCount.decrementAndGet();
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
    @Scheduled(fixedDelay = 500)
    void synchronizeDecisions() {
        if (durable == null) return;
        durable.expire();
        Map<String, ApprovalDecision> resolved =
                durable.resolved(pending.keySet());
        for (Map.Entry<String, ApprovalDecision> decision : resolved.entrySet()) {
            PendingApproval completed = pending.remove(decision.getKey());
            if (completed != null) {
                pendingCount.decrementAndGet();
                completed.future().complete(decision.getValue());
            }
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void cleanupExpired() {
        if (durable != null) {
            synchronizeDecisions();
            // Belt-and-suspenders: sweep any in-memory entries whose
            // creation time has passed APPROVAL_TIMEOUT_SECONDS + 60 s.
            // This reclaims slots whose orTimeout fired but whose
            // whenComplete callback lost the race, or entries that were
            // inserted just before a future durable.create() exception
            // handler could remove them.
            Instant durableCutoff = Instant.now().minusSeconds(
                    timeoutSeconds() + 60);
            pending.entrySet().removeIf(entry -> {
                PendingApproval approval = entry.getValue();
                if (approval.createdAt().isBefore(durableCutoff)) {
                    pendingCount.decrementAndGet();
                    approval.future().complete(ApprovalDecision.REJECTED);
                    log.info("Stale durable approval cleaned up: "
                            + "approvalId={}", entry.getKey());
                    return true;
                }
                return false;
            });
            return;
        }
        Instant cutoff = Instant.now().minusSeconds(
                timeoutSeconds() + 30);
        pending.entrySet().removeIf(entry -> {
            PendingApproval approval = entry.getValue();
            if (approval.createdAt().isBefore(cutoff)) {
                pendingCount.decrementAndGet();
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
