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

import java.util.Set;

/** A workspace read is authorized for its live execution, never by a previous transcript. */
public final class WorkspaceHistory {
    public static final String SKILL = "read_skill";
    public static final String MEMORY = "search_memory";
    public static final String SEARCH = "search_conversations";
    public static final String READ = "read_conversation";
    public static final String ARTIFACT = "read_artifact";
    public static final Set<String> LOOKUPS = Set.of(MEMORY, SEARCH, READ, ARTIFACT);

    private WorkspaceHistory() {}

    static boolean executionOnly(String name) {
        String normalized = name.strip().toLowerCase(java.util.Locale.ROOT);
        return LOOKUPS.contains(normalized) || SKILL.equals(normalized)
                || "forget".equals(normalized) || "remember".equals(normalized);
    }

    static String storedArguments(AccumulatedToolCall call) {
        return executionOnly(call.name())
                ? "{}" : call.arguments();
    }
}
