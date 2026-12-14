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
 * Authoritative outcome of a memory domain operation. Each variant
 * represents a distinct terminal state that the caller (tool handler,
 * REST controller) must translate to its own protocol.
 *
 * <p>No variant silently swallows a mutation failure — every code path
 * produces one of these values, and each value maps to exactly one
 * user-visible or telemetry-visible outcome.
 */
public sealed interface MemoryOperationResult {

    /** New fact created and persisted. */
    record Stored(UserFact fact) implements MemoryOperationResult {}

    /** Existing fact content changed, version incremented. */
    record Edited(UserFact fact) implements MemoryOperationResult {}

    /** One or more facts forgotten (soft-deleted). */
    record Forgotten(int count) implements MemoryOperationResult {}

    /** Target was already forgotten; no mutation performed. */
    record AlreadyForgotten() implements MemoryOperationResult {}

    /** Forget-by-description found no matching facts. */
    record NoMatches() implements MemoryOperationResult {}

    /** Ambiguous forget target; candidates returned for disambiguation. */
    record NeedsClarification(List<FactSummary> candidates)
            implements MemoryOperationResult {}

    /** Content-identical or near-duplicate fact already exists; no mutation. */
    record NoChange(UserFact existingFact) implements MemoryOperationResult {
        NoChange() { this(null); }
    }

    /** No explicit relation signal with candidates above threshold; skipped. */
    record ConservativeSkip() implements MemoryOperationResult {}

    /** Predecessor forgotten, successor created (correction/supersession). */
    record Superseded(UserFact successor, String predecessorId)
            implements MemoryOperationResult {}

    /** Policy denies the operation (module disabled, extraction suspended, etc.). */
    record PolicyDenied(String reason) implements MemoryOperationResult {}

    /** Active fact count reached the configured maximum. */
    record QuotaExceeded(long current, int max)
            implements MemoryOperationResult {}

    /** Malformed, missing, or out-of-range input. */
    record InvalidInput(String reason) implements MemoryOperationResult {}

    /** Target fact does not exist for the given tenant/user. */
    record NotFound() implements MemoryOperationResult {}

    /** Caller lacks authorization (wrong tenant, wrong user, project inaccessible). */
    record Unauthorized(String reason) implements MemoryOperationResult {}

    /** Source message does not exist, is inaccessible, or has a revision mismatch. */
    record GroundingFailed(String reason) implements MemoryOperationResult {}

    /** Supplied version does not match the current fact version. */
    record VersionConflict(int currentVersion) implements MemoryOperationResult {}

    /** Model-initiated correction targeting a user-corrected fact; rejected. */
    record UserCorrectionProtected() implements MemoryOperationResult {}

    /** Batch import summary. */
    record ImportResult(int imported, int skipped, int failed, String message)
            implements MemoryOperationResult {}

    /** Batch forget summary. */
    record BatchForgetResult(int count) implements MemoryOperationResult {}

    /** Lightweight fact summary for clarification candidates. */
    record FactSummary(String id, String content, String category) {}
}
