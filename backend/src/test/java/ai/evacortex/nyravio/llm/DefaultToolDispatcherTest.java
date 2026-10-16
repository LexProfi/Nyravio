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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.tool.BuiltInToolHandler;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class DefaultToolDispatcherTest {

    private static final BuiltInToolRegistry EMPTY_REGISTRY =
            new BuiltInToolRegistry(List.of());

    private final DefaultToolDispatcher dispatcher =
            new DefaultToolDispatcher(EMPTY_REGISTRY);

    private final ToolDispatchContext context =
            new ToolDispatchContext(
                    "test-tenant", "user-1", null, "corr-1", null);

    @Test
    void builtInToolReturnsFailure() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "get_weather", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future).isCompleted();
        ToolCallResult result = future.join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void builtInFailureContainsToolName() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "get_weather", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("get_weather");
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not available");
    }

    @Test
    void externalToolReturnsFailure() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future).isCompleted();
        ToolCallResult result = future.join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void externalFailureContainsServerPrefix() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("myserver");
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not available");
    }

    @Test
    void resultPreservesToolCallId() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "call_42", "some_tool", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_42");
    }

    @Test
    void resultPreservesToolName() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result.toolName())
                .isEqualTo("myserver::search");
    }

    @Test
    void dispatchReturnsCompletedFuture() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "fn", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future.isDone()).isTrue();
        assertThat(future.isCompletedExceptionally()).isFalse();
    }

    @Test
    void multiSeparatorExternalTool() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "org::server::tool", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("org::server");
    }

    @Test
    void registeredHandlerDelegates() {
        BuiltInToolHandler handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "remember";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("remember", "desc", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.SIDE_EFFECT;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "handled"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(registry);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "remember", "{\"fact\":\"test\"}");

        ToolCallResult result =
                disp.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("handled");
    }

    @Test
    void registeredHandlerReceivesCorrectContext() {
        var capturedContext = new ToolDispatchContext[1];

        BuiltInToolHandler handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "test_tool";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("test_tool", "d", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.RESULT_BACK;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                capturedContext[0] = ctx;
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "ok"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(registry);
        var call = new AccumulatedToolCall(
                0, "c1", "test_tool", "{}");

        disp.dispatch(call, context).join();

        assertThat(capturedContext[0]).isSameAs(context);
    }

    @Test
    void unregisteredBuiltInStillFails() {
        var handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "remember";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("remember", "d", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.SIDE_EFFECT;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "ok"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(registry);
        var call = new AccumulatedToolCall(
                0, "c1", "unknown_tool", "{}");

        ToolCallResult result =
                disp.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("unknown_tool")
                .contains("not available");
    }
}
