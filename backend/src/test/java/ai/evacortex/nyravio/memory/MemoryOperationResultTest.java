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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.memory.MemoryImportResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class MemoryOperationResultTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";

    @Test
    void storedCarriesFact() {
        UserFact fact = new UserFact(TENANT, USER, "likes Java", "preference", null, null, null);
        var result = new MemoryOperationResult.Stored(fact);

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
        assertThat(result.fact()).isSameAs(fact);
    }

    @Test
    void alreadyAppliedCarriesExistingFact() {
        UserFact fact = new UserFact(TENANT, USER, "likes Java", "preference", null, null, null);
        var result = new MemoryOperationResult.AlreadyApplied(fact);

        assertThat(result.existing()).isSameAs(fact);
    }

    @Test
    void forgottenCarriesFactsAndCount() {
        UserFact a = new UserFact(TENANT, USER, "fact a", "general", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "fact b", "general", null, null, null);
        var result = new MemoryOperationResult.Forgotten(List.of(a, b), 2);

        assertThat(result.facts()).hasSize(2);
        assertThat(result.count()).isEqualTo(2);
    }

    @Test
    void needsClarificationCarriesCandidates() {
        UserFact a = new UserFact(TENANT, USER, "my email is a@b.com", "identity", null, null, null);
        UserFact b = new UserFact(TENANT, USER, "work email is x@y.com", "identity", null, null, null);
        var result = new MemoryOperationResult.NeedsClarification(List.of(a, b));

        assertThat(result.candidates()).hasSize(2);
    }

    @Test
    void versionConflictCarriesCurrentFact() {
        UserFact fact = new UserFact(TENANT, USER, "current content", "general", null, null, null);
        var result = new MemoryOperationResult.VersionConflict(fact);

        assertThat(result.current()).isSameAs(fact);
    }

    @Test
    void quotaExceededCarriesLimits() {
        var result = new MemoryOperationResult.QuotaExceeded(500, 500);

        assertThat(result.current()).isEqualTo(500);
        assertThat(result.max()).isEqualTo(500);
    }

    @Test
    void invalidInputCarriesFieldAndReason() {
        var result = new MemoryOperationResult.InvalidInput("content", "must not be blank");

        assertThat(result.field()).isEqualTo("content");
        assertThat(result.reason()).isEqualTo("must not be blank");
    }

    @Test
    void policyDeniedCarriesReason() {
        var result = new MemoryOperationResult.PolicyDenied("module disabled");

        assertThat(result.reason()).isEqualTo("module disabled");
    }

    @Test
    void sealedInterfaceExhaustivenessViaSwitchExpression() {
        MemoryOperationResult result = new MemoryOperationResult.NoMatches();
        String label = switch (result) {
            case MemoryOperationResult.Stored r -> "stored";
            case MemoryOperationResult.AlreadyApplied r -> "already_applied";
            case MemoryOperationResult.Corrected r -> "corrected";
            case MemoryOperationResult.Forgotten r -> "forgotten";
            case MemoryOperationResult.NoMatches r -> "no_matches";
            case MemoryOperationResult.NeedsClarification r -> "needs_clarification";
            case MemoryOperationResult.VersionConflict r -> "version_conflict";
            case MemoryOperationResult.PolicyDenied r -> "policy_denied";
            case MemoryOperationResult.QuotaExceeded r -> "quota_exceeded";
            case MemoryOperationResult.InvalidInput r -> "invalid_input";
            case MemoryOperationResult.NotFound r -> "not_found";
            case MemoryOperationResult.ImportResult r -> "import_result";
            case MemoryOperationResult.Unauthorized r -> "unauthorized";
            case MemoryOperationResult.GroundingFailed r -> "grounding_failed";
            case MemoryOperationResult.ResurrectionBlocked r -> "resurrection_blocked";
            case MemoryOperationResult.ConservativeSkip r -> "conservative_skip";
            case MemoryOperationResult.Superseded r -> "superseded";
            case MemoryOperationResult.AlreadyForgotten r -> "already_forgotten";
            case MemoryOperationResult.ExpiredIdentity r -> "expired_identity";
            case MemoryOperationResult.SourceRevisionMismatch r -> "source_revision_mismatch";
            case MemoryOperationResult.ScopeChanged r -> "scope_changed";
            case MemoryOperationResult.BatchForgetResult r -> "batch_forget_result";
        };
        assertThat(label).isEqualTo("no_matches");
    }

    @Test
    void groundingFailedCarriesReason() {
        var result = new MemoryOperationResult.GroundingFailed("source message not found");

        assertThat(result.reason()).isEqualTo("source message not found");
    }

    @Test
    void resurrectionBlockedCarriesOriginalFactId() {
        var result = new MemoryOperationResult.ResurrectionBlocked("fact-123");

        assertThat(result.originalFactId()).isEqualTo("fact-123");
    }

    @Test
    void unauthorizedCarriesReason() {
        var result = new MemoryOperationResult.Unauthorized("no access to project");

        assertThat(result.reason()).isEqualTo("no access to project");
    }

    @Test
    void importResultCarriesSummary() {
        var summary = new MemoryImportResponse(
                12, 10, 2, 1, 0, 0, 1, 0, 2, "done");
        var result = new MemoryOperationResult.ImportResult(summary);

        assertThat(result.summary().imported()).isEqualTo(10);
        assertThat(result.summary().skipped()).isEqualTo(2);
        assertThat(result.summary().totalInFile()).isEqualTo(12);
        assertThat(result.summary().message()).isEqualTo("done");
    }
}
