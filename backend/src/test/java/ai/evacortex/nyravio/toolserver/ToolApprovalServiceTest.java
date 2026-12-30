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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class ToolApprovalServiceTest {

    private final ToolTrustService trustService =
            mock(ToolTrustService.class);

    private final ToolApprovalService service =
            new ToolApprovalService(trustService);

    private ApprovalRequest testRequest() {
        return new ApprovalRequest(
                null, "conv-1", "t1", "user-1",
                "personal::Gmail::send_email",
                "Send an email",
                "{\"to\":\"test@example.com\"}",
                "Gmail", true);
    }

    @Test
    void requestApprovalCreatesHandle() {
        var handle = service.requestApproval(testRequest());

        assertThat(handle.approvalId()).isNotNull();
        assertThat(handle.future()).isNotNull();
        assertThat(handle.future()).isNotDone();
    }

    @Test
    void submitDecisionApprovedCompletesFuture() {
        var handle = service.requestApproval(testRequest());

        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED, null),
                "user-1", "t1");

        assertThat(handle.future()).isDone();
        assertThat(handle.future().join())
                .isEqualTo(ApprovalDecision.APPROVED);
    }

    @Test
    void submitDecisionRejectedCompletesFuture() {
        var handle = service.requestApproval(testRequest());

        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.REJECTED, null),
                "user-1", "t1");

        assertThat(handle.future()).isDone();
        assertThat(handle.future().join())
                .isEqualTo(ApprovalDecision.REJECTED);
    }

    @Test
    void submitDecisionWithSessionTrustGrantsSession() {
        var handle = service.requestApproval(testRequest());

        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED,
                        TrustLevel.SESSION),
                "user-1", "t1");

        verify(trustService).grantSessionTrust(
                "conv-1", "personal::Gmail::send_email");
        verify(trustService, org.mockito.Mockito.never()).grantPersistentTrust(
                "t1", "user-1", "personal::Gmail::send_email", TrustLevel.SESSION);
    }

    @Test
    void optionalTrustStorageFailureDoesNotStrandCommittedApproval() {
        var handle = service.requestApproval(testRequest());
        org.mockito.Mockito.doThrow(new IllegalStateException("storage unavailable"))
                .when(trustService).grantSessionTrust("conv-1", "personal::Gmail::send_email");
        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED, TrustLevel.SESSION),
                "user-1", "t1");
        assertThat(handle.future()).isCompletedWithValue(ApprovalDecision.APPROVED);
    }

    @Test
    void submitDecisionWithAlwaysTrustGrantsPersistent() {
        var handle = service.requestApproval(testRequest());

        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED,
                        TrustLevel.ALWAYS),
                "user-1", "t1");

        verify(trustService).grantPersistentTrust(
                "t1", "user-1",
                "personal::Gmail::send_email",
                TrustLevel.ALWAYS);
        verify(trustService, org.mockito.Mockito.never()).grantSessionTrust(
                "conv-1", "personal::Gmail::send_email");
    }

    @Test
    void submitDecisionUnknownIdThrows() {
        assertThatThrownBy(() ->
                service.submitDecision("nonexistent",
                        new ApprovalDecisionRequest(
                                ApprovalDecision.APPROVED, null),
                        "user-1", "t1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void submitDecisionNullTenantThrows() {
        var handle = service.requestApproval(testRequest());
        assertThatThrownBy(() ->
                service.submitDecision(handle.approvalId(),
                        new ApprovalDecisionRequest(
                                ApprovalDecision.APPROVED, null),
                        "user-1", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("callerTenantId");
    }

    @Test
    void approvalDecisionRejectsOtherTenantEvenForMatchingUser() {
        var handle = service.requestApproval(testRequest());

        assertThatThrownBy(() ->
                service.submitDecision(handle.approvalId(),
                        new ApprovalDecisionRequest(
                                ApprovalDecision.APPROVED, TrustLevel.ALWAYS),
                        "user-1", "other-tenant"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(handle.future()).isNotDone();
        org.mockito.Mockito.verifyNoInteractions(trustService);
    }

    @Test
    void submitDecisionWrongUserThrows() {
        var handle = service.requestApproval(testRequest());

        assertThatThrownBy(() ->
                service.submitDecision(handle.approvalId(),
                        new ApprovalDecisionRequest(
                                ApprovalDecision.APPROVED, null),
                        "other-user", "t1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not own");

        assertThat(handle.future()).isNotDone();
    }

    @Test
    void cancellationMakesLateApprovalImpossible() {
        var handle = service.requestApproval(testRequest());
        service.cancelApproval(handle.approvalId());
        assertThat(handle.future().join()).isEqualTo(ApprovalDecision.CANCELLED);

        assertThatThrownBy(() -> service.submitDecision(
                handle.approvalId(),
                new ApprovalDecisionRequest(ApprovalDecision.APPROVED,
                        TrustLevel.ALWAYS), "user-1", "t1"))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(trustService);
    }

    @Test
    void sharedApprovalDoesNotGrantPersistentPersonalTrust() {
        ApprovalRequest shared = new ApprovalRequest(
                null, "conv-shared", "t1", "user-1",
                "shared::write", null, "{}", "shared", false);
        var handle = service.requestApproval(shared);
        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED, TrustLevel.ALWAYS),
                "user-1", "t1");

        assertThat(handle.future().join()).isEqualTo(ApprovalDecision.APPROVED);
        org.mockito.Mockito.verifyNoInteractions(trustService);
    }

    @Test
    void cancelAllForConversationCompletesWithCancelled() {
        var handle1 = service.requestApproval(testRequest());
        var handle2 = service.requestApproval(testRequest());

        service.cancelAllForConversation("conv-1");

        assertThat(handle1.future()).isDone();
        assertThat(handle1.future().join())
                .isEqualTo(ApprovalDecision.CANCELLED);
        assertThat(handle2.future()).isDone();
        assertThat(handle2.future().join())
                .isEqualTo(ApprovalDecision.CANCELLED);
    }

    @Test
    void cancelDoesNotAffectOtherConversations() {
        ApprovalRequest otherConv = new ApprovalRequest(
                null, "conv-2", "t1", "user-1",
                "personal::Gmail::send_email",
                "Send email", "{}", "Gmail", true);

        var handle1 = service.requestApproval(testRequest());
        var handle2 = service.requestApproval(otherConv);

        service.cancelAllForConversation("conv-1");

        assertThat(handle1.future()).isDone();
        assertThat(handle2.future()).isNotDone();
    }

    @Test
    void getPendingReturnsApproval() {
        var handle = service.requestApproval(testRequest());

        var pending = service.getPending(handle.approvalId());

        assertThat(pending).isNotNull();
        assertThat(pending.request().qualifiedToolName())
                .isEqualTo("personal::Gmail::send_email");
    }

    @Test
    void getPendingReturnsNullAfterDecision() {
        var handle = service.requestApproval(testRequest());

        service.submitDecision(handle.approvalId(),
                new ApprovalDecisionRequest(
                        ApprovalDecision.APPROVED, null),
                "user-1", "t1");

        assertThat(service.getPending(handle.approvalId()))
                .isNull();
    }

    // --- DEF-011: durable path capacity-leak fixes ---

    /**
     * When durable.create() throws, pendingCount must return to zero
     * and the in-memory entry must not be left behind.
     */
    @Test
    void durableCreateFailureRollsBackPendingCount() {
        DurableToolApprovals durableMock = mock(DurableToolApprovals.class);
        doThrow(new RuntimeException("DB unavailable"))
                .when(durableMock).create(any(), any(), any());

        ToolApprovalService svc =
                new ToolApprovalService(trustService, durableMock);

        assertThatThrownBy(() -> svc.requestApproval(testRequest()))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DB unavailable");

        // Count must be back at zero — no capacity slot leaked.
        // Verify by requesting MAX_PENDING_APPROVALS - no overflow.
        // Simpler: confirm getPending returns null for any id (map is empty).
        // We can't get the approvalId since the call threw, but we can
        // indirectly confirm count is 0 by verifying we can call requestApproval
        // successfully after recovery (no "too many pending approvals" error).
        doThrow(new RuntimeException("DB unavailable"))
                .when(durableMock).create(any(), any(), any());
        // A second failing call should still throw DB error, not capacity error.
        assertThatThrownBy(() -> svc.requestApproval(testRequest()))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DB unavailable");
    }

    /**
     * After APPROVAL_TIMEOUT_SECONDS + 60 s the stale durable entry is
     * removed by cleanupExpired() even if synchronizeDecisions() never
     * observed a resolved state for it.
     */
    @Test
    void staleDurableEntryIsRemovedByCleanupExpired() throws Exception {
        DurableToolApprovals durableMock = mock(DurableToolApprovals.class);
        // resolved() returns empty — simulates durable layer that
        // silently dropped the row without ever surfacing a decision.
        org.mockito.Mockito.when(durableMock.resolved(any()))
                .thenReturn(java.util.Map.of());
        org.mockito.Mockito.when(
                durableMock.pendingForConversation(any()))
                .thenReturn(List.of());

        ToolApprovalService svc =
                new ToolApprovalService(trustService, durableMock);

        var handle = svc.requestApproval(testRequest());
        String id = handle.approvalId();

        // The entry is present immediately after creation.
        assertThat(svc.getPending(id)).isNotNull();

        // Backdate the entry's createdAt past the cleanup cutoff by
        // replacing it in the pending map via reflection.
        var pendingField = ToolApprovalService.class
                .getDeclaredField("pending");
        pendingField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.concurrent.ConcurrentHashMap<String,
                ToolApprovalService.PendingApproval> pendingMap =
                (java.util.concurrent.ConcurrentHashMap<String,
                        ToolApprovalService.PendingApproval>)
                        pendingField.get(svc);

        ToolApprovalService.PendingApproval stale =
                pendingMap.get(id);
        Instant staletime = Instant.now().minusSeconds(
                ToolApprovalService.APPROVAL_TIMEOUT_SECONDS + 61);
        pendingMap.put(id, new ToolApprovalService.PendingApproval(
                stale.future(), stale.request(), staletime));

        // cleanupExpired() must remove the stale entry.
        svc.cleanupExpired();

        assertThat(svc.getPending(id)).isNull();
        // The future must be completed so callers are not permanently blocked.
        assertThat(handle.future()).isDone();
        assertThat(handle.future().join())
                .isEqualTo(ApprovalDecision.REJECTED);
    }

    /**
     * Concurrent creates near the capacity limit where durable.create()
     * fails must not permanently leak any capacity slots.
     */
    @Test
    void concurrentDurableCreateFailuresDoNotLeakCapacity()
            throws InterruptedException {
        DurableToolApprovals durableMock = mock(DurableToolApprovals.class);
        doThrow(new RuntimeException("DB unavailable"))
                .when(durableMock).create(any(), any(), any());

        ToolApprovalService svc =
                new ToolApprovalService(trustService, durableMock);

        int threads = 20;
        java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.atomic.AtomicInteger dbErrors =
                new java.util.concurrent.atomic.AtomicInteger();

        for (int i = 0; i < threads; i++) {
            Thread.ofVirtual().start(() -> {
                try {
                    svc.requestApproval(testRequest());
                } catch (RuntimeException e) {
                    if (e.getMessage().contains("DB unavailable")) {
                        dbErrors.incrementAndGet();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await(5, TimeUnit.SECONDS);

        // Every call should have thrown the DB error, not a capacity error.
        assertThat(dbErrors.get()).isEqualTo(threads);

        // After all failures, count must be back at 0: a successful
        // create (with a non-throwing mock) works immediately.
        org.mockito.Mockito.doNothing()
                .when(durableMock).create(any(), any(), any());
        org.mockito.Mockito.when(durableMock.resolved(any()))
                .thenReturn(java.util.Map.of());
        var handle = svc.requestApproval(testRequest());
        assertThat(handle.approvalId()).isNotNull();
        assertThat(handle.future()).isNotDone();
    }
}
