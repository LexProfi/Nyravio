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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.List;

public final class ToolBudgetEnforcer {

    private ToolBudgetEnforcer() {}

    public static EnforcementResult enforce(
            List<ToolDefinition> tools, int budgetTokens) {

        return enforce(tools, budgetTokens, false);
    }

    static EnforcementResult enforce(List<ToolDefinition> tools, int budgetTokens, boolean conversationHit) {
        if (tools == null || tools.isEmpty()) return new EnforcementResult(List.of(), List.of(), 0);
        var included = new ArrayList<ToolDefinition>();
        var excluded = new ArrayList<String>();
        int used = 0;
        // Admit both memory operations together because they share one policy instruction.
        var memory = tools.stream().filter(t -> memoryOperation(t.name())).toList();
        boolean memoryDecided = false;
        boolean memoryIncluded = false;
        // A reader can only use IDs from a search in this execution.
        var ordered = new ArrayList<>(tools);
        if (!conversationHit) ordered.sort(java.util.Comparator.comparing(t -> "read_conversation".equals(t.name())));
        boolean canRead = conversationHit;
        for (var tool : ordered) {
            if (memoryOperation(tool.name())) {
                if (!memoryDecided) {
                    int pair = TokenEstimator.estimateToolDefinitions(memory);
                    memoryIncluded = memory.stream().map(ToolDefinition::name).distinct().count() == 2
                            && pair <= budgetTokens - used;
                    if (memoryIncluded) used += pair;
                    memoryDecided = true;
                }
                if (memoryIncluded) included.add(tool);
                else excluded.add(tool.name());
                continue;
            }
            int cost = TokenEstimator.estimateToolDefinition(tool);
            if (cost > budgetTokens - used || (!canRead && "read_conversation".equals(tool.name()))) {
                excluded.add(tool.name());
                continue;
            }
            included.add(tool);
            used += cost;
            canRead |= "search_conversations".equals(tool.name());
        }
        return new EnforcementResult(List.copyOf(included), List.copyOf(excluded), used);
    }

    private static boolean memoryOperation(String name) {
        return "remember".equals(name) || "forget".equals(name);
    }

    public record EnforcementResult(
            List<ToolDefinition> includedTools,
            List<String> excludedToolNames,
            int totalTokens
    ) {}
}
