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
import org.springframework.stereotype.Service;

@Service
public class RememberToolHandler implements BuiltInToolHandler {

    static final String TOOL_NAME = "remember";

    static final String DESCRIPTION =
            "Store a personal fact about the user for future conversations";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"fact":{"type":"string",\
            "description":"A declarative sentence about the user"},\
            "category":{"type":"string","enum":["identity","profession",\
            "project","preference","relationship","location",\
            "technical_skill","communication_style","uncategorized"]}},\
            "required":["fact"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    @Override
    public String toolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolDefinition toolDefinition() {
        return DEFINITION;
    }

    @Override
    public ToolExecutionType executionType() {
        return ToolExecutionType.SIDE_EFFECT;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        return CompletableFuture.completedFuture(
                new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Personal memory service is not configured"));
    }
}
