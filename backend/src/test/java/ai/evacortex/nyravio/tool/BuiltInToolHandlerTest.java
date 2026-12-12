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
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class BuiltInToolHandlerTest {

    private final BuiltInToolHandler handler = new BuiltInToolHandler() {
        @Override
        public String toolName() {
            return "test_tool";
        }

        @Override
        public ToolDefinition toolDefinition() {
            return new ToolDefinition("test_tool", "A test tool",
                    "{\"type\":\"object\"}");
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
                    new ToolCallResult.Success(
                            call.toolCallId(), call.name(),
                            "test result"));
        }
    };

    @Test
    void interfaceContractToolName() {
        assertThat(handler.toolName()).isEqualTo("test_tool");
    }

    @Test
    void interfaceContractToolDefinition() {
        ToolDefinition def = handler.toolDefinition();
        assertThat(def.name()).isEqualTo("test_tool");
        assertThat(def.description()).isEqualTo("A test tool");
        assertThat(def.parametersSchema()).isNotBlank();
    }

    @Test
    void interfaceContractExecute() {
        var call = new AccumulatedToolCall(0, "c1", "test_tool", "{}");
        var ctx = new ToolDispatchContext(
                "tenant", "user-1", null, null, null);

        ToolCallResult result = handler.execute(call, ctx).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("test result");
    }
}
