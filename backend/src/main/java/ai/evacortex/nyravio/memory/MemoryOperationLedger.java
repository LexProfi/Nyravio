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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Records the canonical outcome of tool-dispatched memory mutations,
 * keyed by the ToolExecutionLedger reservation identity. On replay,
 * the original outcome is returned without re-executing the mutation.
 *
 * <p>This is intentionally minimal: no temporal protocol, no state
 * machine — just an append-once record per operation identity that
 * enables deterministic replay.
 */
@Service
public class MemoryOperationLedger {

    public enum OutcomeType {
        STORED, SUPERSEDED, FORGOTTEN, NO_CHANGE
    }

    public record CanonicalOutcome(
            String operationId,
            OutcomeType outcomeType,
            String factId,
            String predecessorId,
            String payloadHash
    ) {}

    private final JdbcTemplate jdbc;

    public MemoryOperationLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records the canonical outcome for an operation. Silently ignores
     * duplicate inserts (idempotent) — the first recorded outcome wins.
     */
    public void recordOutcome(String operationId, String tenantId, String userId,
                              OutcomeType outcomeType, String factId,
                              String predecessorId) {
        recordOutcome(operationId, tenantId, userId, outcomeType,
                factId, predecessorId, null);
    }

    /**
     * Records the canonical outcome with a payload hash for replay
     * verification. The hash binds the outcome to the specific
     * operation parameters, preventing silent replay of colliding IDs.
     */
    public void recordOutcome(String operationId, String tenantId, String userId,
                              OutcomeType outcomeType, String factId,
                              String predecessorId, String payloadHash) {
        if (operationId == null) {
            return;
        }
        try {
            jdbc.update("INSERT INTO memory_operation_outcomes "
                    + "(operation_id, tenant_id, user_id, outcome_type, "
                    + "fact_id, predecessor_id, payload_hash, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    operationId, tenantId, userId, outcomeType.name(),
                    factId, predecessorId, payloadHash,
                    Timestamp.from(Instant.now()));
        } catch (org.springframework.dao.DataIntegrityViolationException ignored) {
            // Duplicate operation_id — first outcome wins
        }
    }

    /**
     * Retrieves the canonical outcome for replay detection. Returns
     * empty when no outcome has been recorded for this operation.
     */
    public Optional<CanonicalOutcome> findOutcome(String operationId,
                                                   String tenantId,
                                                   String userId) {
        if (operationId == null) {
            return Optional.empty();
        }
        List<CanonicalOutcome> rows = jdbc.query(
                "SELECT operation_id, outcome_type, fact_id, predecessor_id, "
                        + "payload_hash "
                        + "FROM memory_operation_outcomes "
                        + "WHERE operation_id = ? AND tenant_id = ? AND user_id = ?",
                (rs, row) -> new CanonicalOutcome(
                        rs.getString(1),
                        OutcomeType.valueOf(rs.getString(2)),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5)),
                operationId, tenantId, userId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    /**
     * Computes a SHA-256 hash of the given payload components for
     * binding an operation outcome to its canonical parameters.
     */
    public static String computePayloadHash(String... components) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String component : components) {
                if (component != null) {
                    digest.update(component.getBytes(StandardCharsets.UTF_8));
                }
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
