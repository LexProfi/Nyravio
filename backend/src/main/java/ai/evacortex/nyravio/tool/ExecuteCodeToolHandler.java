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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "nyravio.tools.code-execution.enabled", havingValue = "true")
public class ExecuteCodeToolHandler implements BuiltInToolHandler {

    private static final Logger log =
            LoggerFactory.getLogger(ExecuteCodeToolHandler.class);

    static final String TOOL_NAME = "execute_code";

    static final String DESCRIPTION =
            "Execute code in a sandboxed environment";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"language":{"type":"string",\
            "enum":["python","javascript","shell"],\
            "description":"Programming language to execute"},\
            "source_code":{"type":"string",\
            "description":"Source code to execute"},\
            "input_files":{"type":"array","items":{"type":"object",\
            "properties":{"reference":{"type":"string"}},\
            "required":["reference"]},\
            "description":"Optional input file references"}},\
            "required":["language","source_code"]}""";

    private static final ToolDefinition DEFINITION =
            new ToolDefinition(TOOL_NAME, DESCRIPTION, PARAMETERS_SCHEMA);

    ExecuteCodeToolHandler() {
        log.warn("Code execution tool enabled but no sandbox backend is "
                + "configured — all invocations will fail. Set "
                + "nyravio.tools.code-execution.enabled=false to suppress.");
    }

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
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        return CompletableFuture.completedFuture(
                new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Code execution sandbox is not configured"));
    }
}
