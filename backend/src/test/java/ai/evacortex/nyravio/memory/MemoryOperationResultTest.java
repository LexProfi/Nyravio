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

import ai.evacortex.nyravio.memory.MemoryOperationResult.AlreadyForgotten;
import ai.evacortex.nyravio.memory.MemoryOperationResult.BatchForgetResult;
import ai.evacortex.nyravio.memory.MemoryOperationResult.ConservativeSkip;
import ai.evacortex.nyravio.memory.MemoryOperationResult.Edited;
import ai.evacortex.nyravio.memory.MemoryOperationResult.FactSummary;
import ai.evacortex.nyravio.memory.MemoryOperationResult.Forgotten;
import ai.evacortex.nyravio.memory.MemoryOperationResult.GroundingFailed;
import ai.evacortex.nyravio.memory.MemoryOperationResult.ImportResult;
import ai.evacortex.nyravio.memory.MemoryOperationResult.InvalidInput;
import ai.evacortex.nyravio.memory.MemoryOperationResult.NeedsClarification;
import ai.evacortex.nyravio.memory.MemoryOperationResult.NoChange;
import ai.evacortex.nyravio.memory.MemoryOperationResult.NoMatches;
import ai.evacortex.nyravio.memory.MemoryOperationResult.NotFound;
import ai.evacortex.nyravio.memory.MemoryOperationResult.PolicyDenied;
import ai.evacortex.nyravio.memory.MemoryOperationResult.QuotaExceeded;
import ai.evacortex.nyravio.memory.MemoryOperationResult.Stored;
import ai.evacortex.nyravio.memory.MemoryOperationResult.Superseded;
import ai.evacortex.nyravio.memory.MemoryOperationResult.Unauthorized;
import ai.evacortex.nyravio.memory.MemoryOperationResult.UserCorrectionProtected;
import ai.evacortex.nyravio.memory.MemoryOperationResult.VersionConflict;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class MemoryOperationResultTest {

    private static UserFact sampleFact() {
        return new UserFact("t1", "u1", "Likes cats", "preference",
                "conv1", "proj1", 0.9);
    }

    // ---------------------------------------------------------------
    // 1. Variant instantiation and field access
    // ---------------------------------------------------------------

    @Test
    void storedVariantExposesUnderlyingFact() {
        UserFact fact = sampleFact();
        var result = new Stored(fact);

        assertThat(result.fact()).isSameAs(fact);
        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void editedVariantExposesUnderlyingFact() {
        UserFact fact = sampleFact();
        var result = new Edited(fact);

        assertThat(result.fact()).isSameAs(fact);
        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void forgottenVariantExposesCount() {
        var result = new Forgotten(5);

        assertThat(result.count()).isEqualTo(5);
    }

    @Test
    void alreadyForgottenVariantIsInstantiable() {
        var result = new AlreadyForgotten();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void noMatchesVariantIsInstantiable() {
        var result = new NoMatches();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void needsClarificationVariantExposesCandidates() {
        var candidates = List.of(
                new FactSummary("id1", "content1", "cat1"),
                new FactSummary("id2", "content2", "cat2"));
        var result = new NeedsClarification(candidates);

        assertThat(result.candidates()).hasSize(2);
        assertThat(result.candidates()).isSameAs(candidates);
    }

    @Test
    void noChangeVariantIsInstantiable() {
        var result = new NoChange();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void conservativeSkipVariantIsInstantiable() {
        var result = new ConservativeSkip();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void supersededVariantExposesSuccessorAndPredecessorId() {
        UserFact successor = sampleFact();
        var result = new Superseded(successor, "pred-123");

        assertThat(result.successor()).isSameAs(successor);
        assertThat(result.predecessorId()).isEqualTo("pred-123");
    }

    @Test
    void policyDeniedVariantExposesReason() {
        var result = new PolicyDenied("module disabled");

        assertThat(result.reason()).isEqualTo("module disabled");
    }

    @Test
    void quotaExceededVariantExposesCurrentAndMax() {
        var result = new QuotaExceeded(500L, 500);

        assertThat(result.current()).isEqualTo(500L);
        assertThat(result.max()).isEqualTo(500);
    }

    @Test
    void invalidInputVariantExposesReason() {
        var result = new InvalidInput("content blank");

        assertThat(result.reason()).isEqualTo("content blank");
    }

    @Test
    void notFoundVariantIsInstantiable() {
        var result = new NotFound();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void unauthorizedVariantExposesReason() {
        var result = new Unauthorized("wrong tenant");

        assertThat(result.reason()).isEqualTo("wrong tenant");
    }

    @Test
    void groundingFailedVariantExposesReason() {
        var result = new GroundingFailed("message not found");

        assertThat(result.reason()).isEqualTo("message not found");
    }

    @Test
    void versionConflictVariantExposesCurrentVersion() {
        var result = new VersionConflict(7);

        assertThat(result.currentVersion()).isEqualTo(7);
    }

    @Test
    void userCorrectionProtectedVariantIsInstantiable() {
        var result = new UserCorrectionProtected();

        assertThat(result).isInstanceOf(MemoryOperationResult.class);
    }

    @Test
    void importResultVariantExposesAllFields() {
        var result = new ImportResult(10, 3, 1, "partial success");

        assertThat(result.imported()).isEqualTo(10);
        assertThat(result.skipped()).isEqualTo(3);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.message()).isEqualTo("partial success");
    }

    @Test
    void batchForgetResultVariantExposesCount() {
        var result = new BatchForgetResult(42);

        assertThat(result.count()).isEqualTo(42);
    }

    // ---------------------------------------------------------------
    // 2. Pattern matching over all variants
    // ---------------------------------------------------------------

    @Test
    void switchExpressionCoversAllVariants() {
        List<MemoryOperationResult> allVariants = List.of(
                new Stored(sampleFact()),
                new Edited(sampleFact()),
                new Forgotten(1),
                new AlreadyForgotten(),
                new NoMatches(),
                new NeedsClarification(List.of()),
                new NoChange(),
                new ConservativeSkip(),
                new Superseded(sampleFact(), "pred"),
                new PolicyDenied("reason"),
                new QuotaExceeded(10L, 20),
                new InvalidInput("bad"),
                new NotFound(),
                new Unauthorized("no"),
                new GroundingFailed("gone"),
                new VersionConflict(1),
                new UserCorrectionProtected(),
                new ImportResult(0, 0, 0, "empty"),
                new BatchForgetResult(0));

        for (MemoryOperationResult result : allVariants) {
            String label = classifyViaSwitch(result);
            assertThat(label)
                    .as("pattern match label for %s", result.getClass().getSimpleName())
                    .isNotBlank();
        }
    }

    /**
     * Exhaustive switch expression. The compiler enforces that all
     * permitted subtypes are covered because the interface is sealed.
     */
    private static String classifyViaSwitch(MemoryOperationResult result) {
        return switch (result) {
            case Stored s -> "stored:" + s.fact().getId();
            case Edited e -> "edited:" + e.fact().getId();
            case Forgotten f -> "forgotten:" + f.count();
            case AlreadyForgotten af -> "already-forgotten";
            case NoMatches nm -> "no-matches";
            case NeedsClarification nc -> "needs-clarification:" + nc.candidates().size();
            case NoChange nch -> "no-change";
            case ConservativeSkip cs -> "conservative-skip";
            case Superseded s -> "superseded:" + s.predecessorId();
            case PolicyDenied pd -> "policy-denied:" + pd.reason();
            case QuotaExceeded qe -> "quota-exceeded:" + qe.current() + "/" + qe.max();
            case InvalidInput ii -> "invalid-input:" + ii.reason();
            case NotFound nf -> "not-found";
            case Unauthorized u -> "unauthorized:" + u.reason();
            case GroundingFailed gf -> "grounding-failed:" + gf.reason();
            case VersionConflict vc -> "version-conflict:" + vc.currentVersion();
            case UserCorrectionProtected ucp -> "user-correction-protected";
            case ImportResult ir -> "import:" + ir.imported();
            case BatchForgetResult bf -> "batch-forget:" + bf.count();
        };
    }

    // ---------------------------------------------------------------
    // 3. FactSummary record correctness
    // ---------------------------------------------------------------

    @Test
    void factSummaryFieldsAreAccessible() {
        var summary = new FactSummary("fact-42", "user prefers dark mode", "preference");

        assertThat(summary.id()).isEqualTo("fact-42");
        assertThat(summary.content()).isEqualTo("user prefers dark mode");
        assertThat(summary.category()).isEqualTo("preference");
    }

    @Test
    void factSummaryEqualsAndHashCodeFollowRecordSemantics() {
        var a = new FactSummary("id1", "content", "cat");
        var b = new FactSummary("id1", "content", "cat");
        var c = new FactSummary("id2", "content", "cat");

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a).isNotEqualTo(c);
    }

    @Test
    void factSummaryToStringContainsFieldValues() {
        var summary = new FactSummary("id1", "some content", "general");

        String str = summary.toString();
        assertThat(str).contains("id1");
        assertThat(str).contains("some content");
        assertThat(str).contains("general");
    }

    // ---------------------------------------------------------------
    // 4. Sealed permits clause includes all expected variants
    // ---------------------------------------------------------------

    @Test
    void sealedInterfacePermitsAllExpectedVariants() {
        Class<?>[] permitted = MemoryOperationResult.class.getPermittedSubclasses();
        assertThat(permitted).isNotNull();

        Set<String> permittedNames = Arrays.stream(permitted)
                .map(Class::getSimpleName)
                .collect(Collectors.toSet());

        Set<String> expectedVariants = Set.of(
                "Stored",
                "Edited",
                "Forgotten",
                "AlreadyForgotten",
                "NoMatches",
                "NeedsClarification",
                "NoChange",
                "ConservativeSkip",
                "Superseded",
                "PolicyDenied",
                "QuotaExceeded",
                "InvalidInput",
                "NotFound",
                "Unauthorized",
                "GroundingFailed",
                "VersionConflict",
                "UserCorrectionProtected",
                "ImportResult",
                "BatchForgetResult");

        assertThat(permittedNames).containsAll(expectedVariants);
        assertThat(permittedNames)
                .as("no unexpected permitted subtypes beyond the known variants")
                .hasSize(expectedVariants.size());
    }
}
