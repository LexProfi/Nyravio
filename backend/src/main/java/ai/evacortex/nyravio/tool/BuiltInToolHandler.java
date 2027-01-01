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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.concurrent.CompletableFuture;
import tools.jackson.databind.JsonNode;

public interface BuiltInToolHandler {

    /** Keep optional enum arguments aligned with the schema exposed by the handler. */
    static boolean validChoice(JsonNode args, JsonNode properties, String key) {
        if (!args.has(key)) return true;
        for (var choice : properties.path(key).path("enum")) {
            if (choice.equals(args.get(key))) return true;
        }
        return false;
    }

    String toolName();

    ToolDefinition toolDefinition();

    default ToolDefinition definitionFor(ai.evacortex.nyravio.llm.ChatCompletionRequest request) {
        return toolDefinition();
    }

    ToolExecutionType executionType();

    default boolean availableFor(ai.evacortex.nyravio.llm.ChatCompletionRequest request,
                                 ai.evacortex.nyravio.llm.ProviderRoute route) {
        return isAvailable();
    }

    default boolean canRunConcurrently() { return false; }

    default boolean isAvailable() { return true; }

    CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context);
}
