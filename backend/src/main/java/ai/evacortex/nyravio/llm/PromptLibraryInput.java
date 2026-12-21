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
package ai.evacortex.nyravio.llm;

/** Client-provided library instructions validated before managed history writes and at dispatch. */
public final class PromptLibraryInput {
    public static final String KEY = "prompt_system_component";
    private static final int MAX_LENGTH = 50_000;

    private PromptLibraryInput() {}

    public static void validate(String component) {
        if (component != null && component.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Prompt Library instructions exceed the maximum length");
        }
    }
}
