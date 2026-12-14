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
package ai.evacortex.nyravio.embedding;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serializes and deserializes embedding vectors to/from the pgvector
 * text format {@code [0.1,0.2,0.3]}.
 *
 * <p>This format is understood by PostgreSQL's pgvector extension for
 * text-to-vector casting and is also valid for H2 TEXT column storage.
 */
public final class VectorSerializer {

    private static final Logger log = LoggerFactory.getLogger(VectorSerializer.class);

    public static boolean isValid(float[] vector, int dimensions) {
        if (dimensions <= 0 || vector == null || vector.length != dimensions) {
            return false;
        }
        boolean nonZero = false;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                return false;
            }
            nonZero |= value != 0;
        }
        return nonZero;
    }

    /** Maximum supported embedding dimensions. Prevents OOM on corrupted input. */
    private static final int MAX_DIMENSIONS = 16_384;

    private VectorSerializer() {}

    /**
     * Serialize a float array into pgvector text format.
     *
     * @param vector the embedding vector
     * @return the serialized string, e.g. {@code "[0.1,0.2,0.3]"}
     */
    public static String serialize(float[] vector) {
        if (vector == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(vector.length * 12);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(formatFloat(vector[i]));
        }
        sb.append(']');
        return sb.toString();
    }

    /**
     * Format a float value for pgvector, avoiding scientific notation
     * (e.g. {@code 1.0E-4}) that pgvector may not parse.
     * Uses {@link Float#toString} for normal values and falls back
     * to {@link java.math.BigDecimal} for scientific notation cases.
     */
    private static String formatFloat(float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(
                    "Vector component must be finite, got: " + value);
        }
        String s = Float.toString(value);
        // Float.toString may produce scientific notation for very small values
        if (s.indexOf('E') >= 0 || s.indexOf('e') >= 0) {
            return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }
        return s;
    }

    /**
     * Converts a float array to the pgvector text literal for use
     * in native SQL queries with {@code cast(:param AS vector)}.
     * Same format as {@link #serialize} but returns the bracket-wrapped
     * string without null handling (throws on null input).
     */
    public static String toPgvectorLiteral(float[] vector) {
        if (vector == null) {
            throw new IllegalArgumentException("Vector must not be null");
        }
        return serialize(vector);
    }

    /**
     * Deserialize a pgvector text representation back to a float array.
     *
     * @param text the serialized vector string
     * @return the float array, or null if the input is null, empty or malformed
     */
    public static float[] deserialize(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return new float[0];
        }
        String[] parts = trimmed.split(",", MAX_DIMENSIONS + 1);
        if (parts.length > MAX_DIMENSIONS) {
            log.warn("Vector deserialization rejected: {} dimensions exceeds limit {}",
                    parts.length, MAX_DIMENSIONS);
            return null;
        }
        float[] vector = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                vector[i] = Float.parseFloat(parts[i].strip());
                if (!Float.isFinite(vector[i])) {
                    log.warn("Vector deserialization rejected: non-finite value at index {}", i);
                    return null;
                }
            }
        } catch (NumberFormatException e) {
            log.warn("Vector deserialization failed: malformed float value in input");
            return null;
        }
        return vector;
    }
}
