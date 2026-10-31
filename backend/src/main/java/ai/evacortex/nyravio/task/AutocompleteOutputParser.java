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
package ai.evacortex.nyravio.task;

public final class AutocompleteOutputParser {

    static final int MAX_OUTPUT_LENGTH = 2000;

    private AutocompleteOutputParser() {}

    static String parse(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return null;
        }

        String cleaned = rawOutput.strip();
        if (cleaned.isEmpty()) {
            return null;
        }

        if (cleaned.length() > MAX_OUTPUT_LENGTH) {
            cleaned = cleaned.substring(0, MAX_OUTPUT_LENGTH);
        }

        return cleaned;
    }
}
