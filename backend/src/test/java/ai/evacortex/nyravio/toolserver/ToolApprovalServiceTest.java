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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.concurrent.CompletableFuture;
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
        verify(trustService).grantPersistentTrust(
                "t1", "user-1", "personal::Gmail::send_email", TrustLevel.SESSION);
    }

    @Test
    void optionalTrustStorageFailureDoesNotStrandCommittedApproval() {
        var handle = service.requestApproval(testRequest());
        org.mockito.Mockito.doThrow(new IllegalStateException("storage unavailable"))
                .when(trustService).grantPersistentTrust(
                        "t1", "user-1", "personal::Gmail::send_email", TrustLevel.SESSION);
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
        verify(trustService).grantSessionTrust(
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
}
