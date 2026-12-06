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

import java.util.List;

/**
 * Typed domain result for personal memory mutations.
 *
 * <p>Every mutation in {@link PersonalMemoryService} returns one of these variants,
 * enabling callers to handle each outcome explicitly without relying on nulls or
 * exceptions for expected domain states.</p>
 */
public sealed interface MemoryOperationResult {

    /** Fact was successfully stored. */
    record Stored(UserFact fact) implements MemoryOperationResult {}

    /** An active fact with identical content already exists. */
    record AlreadyApplied(UserFact existing) implements MemoryOperationResult {}

    /** Fact content was corrected; a correction record was created. */
    record Corrected(UserFact updated, FactCorrection correction)
            implements MemoryOperationResult {}

    /** One or more facts were soft-deleted. */
    record Forgotten(List<UserFact> facts, int count)
            implements MemoryOperationResult {}

    /** No facts matched the description or criteria. */
    record NoMatches() implements MemoryOperationResult {}

    /** Multiple ambiguous matches found — caller must disambiguate. */
    record NeedsClarification(List<UserFact> candidates)
            implements MemoryOperationResult {}

    /** The supplied expected version does not match the current version. */
    record VersionConflict(UserFact current) implements MemoryOperationResult {}

    /** The operation was denied by {@link MemoryOperationPolicy}. */
    record PolicyDenied(String reason) implements MemoryOperationResult {}

    /** The user has reached the maximum number of active facts. */
    record QuotaExceeded(int current, int max) implements MemoryOperationResult {}

    /** A required input field is missing or invalid. */
    record InvalidInput(String field, String reason)
            implements MemoryOperationResult {}

    /** The targeted fact does not exist or is already forgotten. */
    record NotFound() implements MemoryOperationResult {}

    /** The caller lacks permission to perform this operation. */
    record Unauthorized(String reason) implements MemoryOperationResult {}

    /** The source message could not be verified as an authoritative grounding. */
    record GroundingFailed(String reason) implements MemoryOperationResult {}

    /** The operation would resurrect a previously forgotten fact. */
    record ResurrectionBlocked(String originalFactId)
            implements MemoryOperationResult {}

    /** Dedup conservative skip: candidates exist but no explicit relation signal. */
    record ConservativeSkip(String reason) implements MemoryOperationResult {}

    /** Atomic supersession: predecessor forgotten, successor stored. */
    record Superseded(UserFact predecessor, UserFact successor)
            implements MemoryOperationResult {}

    /** Forget of an already-forgotten fact. */
    record AlreadyForgotten(String factId) implements MemoryOperationResult {}

    /** Aggregated result for a bulk import operation (spec §3.14). */
    record ImportResult(MemoryImportResponse summary)
            implements MemoryOperationResult {}

    /** The operation identity has expired — do not proceed as new. */
    record ExpiredIdentity(String reason) implements MemoryOperationResult {}

    /** Source message was edited after extraction dispatch. */
    record SourceRevisionMismatch(int expected, int actual)
            implements MemoryOperationResult {}

    /** Fact scope was changed (e.g. global → project or vice versa). */
    record ScopeChanged(UserFact updated) implements MemoryOperationResult {}

    /** Aggregated per-entry result for a bulk forget operation. */
    record BatchForgetResult(java.util.Map<String, String> outcomes, int forgottenCount)
            implements MemoryOperationResult {}
}
