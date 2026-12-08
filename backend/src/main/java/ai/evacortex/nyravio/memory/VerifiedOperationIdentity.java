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

import java.time.Instant;
import java.util.Objects;

/**
 * Verified, immutable logical operation identity for personal memory mutations.
 *
 * <p>Every memory mutation — whether management API or tool-dispatched — must
 * carry a {@code VerifiedOperationIdentity}. The identity binds a unique
 * operation to its owner, intent, temporal validity and payload.</p>
 *
 * <h3>Invariants</h3>
 * <ul>
 *   <li>One identity belongs to one owner (tenant + user).</li>
 *   <li>One identity corresponds to one immutable intent (commandType + payloadHash).</li>
 *   <li>Temporal validity is set at issuance and never recomputed.</li>
 *   <li>Missing, malformed, foreign, expired or incompatible identity
 *       produces a deterministic refusal without domain mutation.</li>
 * </ul>
 *
 * @param hash         SHA-256 logical operation ID (ledger primary key)
 * @param tenantId     tenant isolation key
 * @param userId       owner identity
 * @param commandType  operation type (REMEMBER, FORGET, CREATE, UPDATE, etc.)
 * @param issuedAt     immutable issuance timestamp
 * @param expiresAt    immutable identity validity end (issuedAt + identityValidity)
 * @param payloadHash  SHA-256 of canonicalized intent (never null for new operations)
 * @param originKind   how the identity was established
 */
public record VerifiedOperationIdentity(
        String hash,
        String tenantId,
        String userId,
        String commandType,
        Instant issuedAt,
        Instant expiresAt,
        String payloadHash,
        OriginKind originKind
) {

    public enum OriginKind {
        /** Server-issued HMAC-signed operation token (management API). */
        MANAGEMENT,
        /** Tool-dispatched via authenticated chat API with provider-assigned call ID. */
        TOOL_CALL
    }

    public VerifiedOperationIdentity {
        Objects.requireNonNull(hash, "hash");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(commandType, "commandType");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(originKind, "originKind");
    }

    /**
     * Tests whether this identity has expired at the given instant.
     * An expired identity must be rejected without domain mutation.
     */
    public boolean isExpiredAt(Instant now) {
        return now.isAfter(expiresAt);
    }
}
