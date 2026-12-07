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

import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Single source of truth for personal-memory configuration parameter
 * validity rules. Both the read-time resolver and write-time validator
 * reference these definitions to ensure consistent type and range checks.
 *
 * <p>Error handling strategy differs by context:
 * <ul>
 *   <li>Write-time: reject the update with a descriptive error.</li>
 *   <li>Read-time, safety-critical: fail-closed (SUSPENDED).</li>
 *   <li>Read-time, non-safety: code-defined fallback + diagnostic event.</li>
 *   <li>Absent setting: normative default.</li>
 * </ul>
 */
final class MemoryConfigRules {

    private MemoryConfigRules() {}

    // ── Integer parameter ranges ──────────────────────────────────────

    static final int MAX_FACTS_MIN = 1;
    static final int MAX_FACTS_MAX = 10_000;

    static final int TOP_K_MIN = 1;
    static final int TOP_K_MAX = 100;

    static final int SYNC_EXPORT_MIN = 1;
    static final int SYNC_EXPORT_MAX = 10_000;

    // ── Double parameter ranges ───────────────────────────────────────

    static final double MIN_RELEVANCE_MIN = 0.0;
    static final double MIN_RELEVANCE_MAX = 1.0;

    static final double FRINGE_MULTIPLIER_MIN = 1.0;
    static final double FRINGE_MULTIPLIER_MAX = 5.0;

    static final double DEDUP_THRESHOLD_MIN = 0.5;
    static final double DEDUP_THRESHOLD_MAX = 1.0;

    // ── Long parameter minimums ───────────────────────────────────────

    static final long REPLAY_WINDOW_MIN = 60;
    static final long TOMBSTONE_RETENTION_MIN = 0;
    static final long IDENTITY_VALIDITY_MIN = 0;

    // ── String parameter bounds ─────────────────────────────────────────

    static final int STRING_MAX_LENGTH = 4000;

    // ── Type + range validation (shared by resolver and validator) ─────

    /**
     * Validates a string field that must be non-blank when present.
     * Absent fields are valid (use default). Rejects non-string types
     * and blank values.
     */
    static Optional<String> checkNonBlankString(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null) {
            return Optional.empty();
        }
        if (!child.isTextual()) {
            return Optional.of("Field '" + field + "' must be a string, got: "
                    + child.getNodeType());
        }
        if (child.asString().isBlank()) {
            return Optional.of("Field '" + field + "' must not be blank");
        }
        if (child.asString().length() > STRING_MAX_LENGTH) {
            return Optional.of("Field '" + field + "' exceeds maximum length of "
                    + STRING_MAX_LENGTH);
        }
        return Optional.empty();
    }

    /**
     * Validates a string field that accepts blank values.
     * Absent fields are valid. Rejects non-string types only.
     */
    static Optional<String> checkString(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null) {
            return Optional.empty();
        }
        if (!child.isTextual()) {
            return Optional.of("Field '" + field + "' must be a string, got: "
                    + child.getNodeType());
        }
        if (child.asString().length() > STRING_MAX_LENGTH) {
            return Optional.of("Field '" + field + "' exceeds maximum length of "
                    + STRING_MAX_LENGTH);
        }
        return Optional.empty();
    }

    /**
     * Validates a boolean JSON field. Returns an error message if the field
     * is present but not a boolean type. Absent fields are valid (use default).
     */
    static Optional<String> checkBoolean(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child != null && !child.isBoolean()) {
            return Optional.of("Field '" + field + "' must be a boolean, got: "
                    + child.getNodeType());
        }
        return Optional.empty();
    }

    /**
     * Validates an integer JSON field for type and range. Returns an error
     * message if the field is present but not integral, or outside [min, max].
     * Absent fields are valid.
     */
    static Optional<String> checkInt(JsonNode node, String field, int min, int max) {
        JsonNode child = node.get(field);
        if (child == null) {
            return Optional.empty();
        }
        if (!child.isIntegralNumber()) {
            return Optional.of("Field '" + field + "' must be an integer, got: "
                    + child.getNodeType());
        }
        // Guard against narrowing overflow: reject values outside int range
        // before comparing against [min, max].
        java.math.BigInteger exact = child.bigIntegerValue();
        if (exact.compareTo(java.math.BigInteger.valueOf(min)) < 0
                || exact.compareTo(java.math.BigInteger.valueOf(max)) > 0) {
            return Optional.of("Field '" + field + "' must be between "
                    + min + " and " + max + ", got: " + exact);
        }
        return Optional.empty();
    }

    /**
     * Validates a double JSON field for type, finiteness and range. Returns
     * an error message if present but not a number, not finite, or outside
     * [min, max]. Absent fields are valid.
     */
    static Optional<String> checkDouble(JsonNode node, String field,
                                         double min, double max) {
        JsonNode child = node.get(field);
        if (child == null) {
            return Optional.empty();
        }
        if (!child.isNumber()) {
            return Optional.of("Field '" + field + "' must be a number, got: "
                    + child.getNodeType());
        }
        double val = child.doubleValue();
        if (!Double.isFinite(val) || val < min || val > max) {
            return Optional.of("Field '" + field + "' must be between "
                    + min + " and " + max + ", got: " + val);
        }
        return Optional.empty();
    }

    /**
     * Validates a long JSON field for type and minimum value. Returns an
     * error message if present but not integral or below minimum.
     * Absent fields are valid.
     */
    static Optional<String> checkLong(JsonNode node, String field, long min) {
        JsonNode child = node.get(field);
        if (child == null) {
            return Optional.empty();
        }
        if (!child.isIntegralNumber()) {
            return Optional.of("Field '" + field + "' must be an integer, got: "
                    + child.getNodeType());
        }
        // Guard against narrowing overflow: use BigInteger for exact comparison.
        java.math.BigInteger exact = child.bigIntegerValue();
        if (exact.compareTo(java.math.BigInteger.valueOf(min)) < 0) {
            return Optional.of("Field '" + field + "' must be >= " + min
                    + ", got: " + exact);
        }
        // Reject values that exceed Long range — they cannot be represented.
        if (exact.bitLength() > 63) {
            return Optional.of("Field '" + field + "' exceeds representable range, got: "
                    + exact);
        }
        return Optional.empty();
    }
}
