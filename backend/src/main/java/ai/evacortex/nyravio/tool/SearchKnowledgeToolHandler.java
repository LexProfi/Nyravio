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
public class SearchKnowledgeToolHandler implements BuiltInToolHandler {

    static final String TOOL_NAME = "search_knowledge";

    static final String DESCRIPTION =
            "Search the knowledge base for relevant information";

    static final String PARAMETERS_SCHEMA = """
            {"type":"object","properties":{"query":{"type":"string",\
            "description":"Natural language search query"},\
            "collection_id":{"type":"string",\
            "description":"Optional collection identifier to restrict search"}},\
            "required":["query"]}""";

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
        return ToolExecutionType.RESULT_BACK;
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(
            AccumulatedToolCall call,
            ToolDispatchContext context) {
        return CompletableFuture.completedFuture(
                new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Knowledge retrieval service is not configured"));
    }
}
