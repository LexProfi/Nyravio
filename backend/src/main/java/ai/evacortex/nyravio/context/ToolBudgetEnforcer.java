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
import java.util.Collections;
import java.util.List;

public final class ToolBudgetEnforcer {

    private ToolBudgetEnforcer() {}

    public static EnforcementResult enforce(
            List<ToolDefinition> tools, int budgetTokens) {

        if (tools == null || tools.isEmpty()) {
            return new EnforcementResult(
                    List.of(), List.of(), 0);
        }

        int totalTokens = TokenEstimator.estimateToolDefinitions(tools);

        if (totalTokens <= budgetTokens) {
            return new EnforcementResult(
                    List.copyOf(tools), List.of(), totalTokens);
        }

        List<ToolDefinition> included = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        int runningTokens = 0;

        for (ToolDefinition tool : tools) {
            int toolTokens = TokenEstimator.estimate(tool.name())
                    + TokenEstimator.estimate(tool.description())
                    + TokenEstimator.estimate(tool.parametersSchema())
                    + TokenEstimator.TOOL_OVERHEAD;

            if (runningTokens + toolTokens <= budgetTokens) {
                included.add(tool);
                runningTokens += toolTokens;
            } else {
                excluded.add(tool.name());
            }
        }

        return new EnforcementResult(
                Collections.unmodifiableList(included),
                Collections.unmodifiableList(excluded),
                runningTokens);
    }

    public record EnforcementResult(
            List<ToolDefinition> includedTools,
            List<String> excludedToolNames,
            int totalTokens
    ) {}
}
