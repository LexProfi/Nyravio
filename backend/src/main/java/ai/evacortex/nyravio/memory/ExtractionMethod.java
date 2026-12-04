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
 * Describes how a user fact was originally captured.
 */
public enum ExtractionMethod {

    /** Extracted by a tool call during a conversation (assistant invoked "remember"). */
    TOOL_EXTRACTION,

    /** User directly provided the fact via the REST API or UI. */
    USER_DIRECT,

    /** Fact was imported from an export file. */
    IMPORT,

    /** Fact was created as a correction of an existing fact. */
    CORRECTION,

    /** Extraction method is not known (legacy data). */
    UNKNOWN;

    /**
     * Parses a stored string value back to the enum, defaulting to {@link #UNKNOWN}.
     */
    public static ExtractionMethod fromString(String value) {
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
