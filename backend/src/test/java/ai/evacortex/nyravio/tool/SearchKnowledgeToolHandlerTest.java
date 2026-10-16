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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import org.junit.jupiter.api.Test;

class SearchKnowledgeToolHandlerTest {

    private final SearchKnowledgeToolHandler handler =
            new SearchKnowledgeToolHandler();

    private final ToolDispatchContext context =
            new ToolDispatchContext(
                    "tenant", "user", null, "corr", null);

    @Test
    void toolName() {
        assertThat(handler.toolName()).isEqualTo("search_knowledge");
    }

    @Test
    void toolDefinitionMatchesName() {
        assertThat(handler.toolDefinition().name())
                .isEqualTo("search_knowledge");
    }

    @Test
    void toolDefinitionHasSchema() {
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("query")
                .contains("collection_id")
                .contains("required");
    }

    @Test
    void executionTypeIsResultBack() {
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.RESULT_BACK);
    }

    @Test
    void executeReturnsFailure() {
        var call = new AccumulatedToolCall(
                0, "c1", "search_knowledge",
                "{\"query\":\"deployment process\"}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("retrieval")
                .contains("not configured");
    }

    @Test
    void executePreservesCallId() {
        var call = new AccumulatedToolCall(
                0, "call_77", "search_knowledge", "{}");

        ToolCallResult result =
                handler.execute(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_77");
    }
}
