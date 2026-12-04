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

/**
 * Identifies who originally authored a user fact.
 */
public enum OriginAuthor {

    /** The human user provided the fact directly. */
    USER,

    /** An AI assistant extracted or inferred the fact. */
    ASSISTANT,

    /** The system created the fact (e.g. migration, project cleanup). */
    SYSTEM,

    /** Origin is not known (legacy data). */
    UNKNOWN;

    /**
     * Parses a stored string value back to the enum, defaulting to {@link #UNKNOWN}.
     */
    public static OriginAuthor fromString(String value) {
        if (value == null || value.isBlank()) {
            return UNKNOWN;
        }
        try {
            return valueOf(value.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }

    /**
     * Returns the lowercase storage representation.
     */
    public String toStorageValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
