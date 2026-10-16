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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class BuiltInToolRegistryTest {

    private static BuiltInToolHandler stubHandler(
            String name, ToolExecutionType type) {
        return new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return name;
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition(name,
                        "Description of " + name,
                        "{\"type\":\"object\"}");
            }

            @Override
            public ToolExecutionType executionType() {
                return type;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext context) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "ok"));
            }
        };
    }

    @Test
    void emptyRegistryHasNoHandlers() {
        var registry = new BuiltInToolRegistry(List.of());

        assertThat(registry.size()).isZero();
        assertThat(registry.toolDefinitions()).isEmpty();
    }

    @Test
    void emptyRegistryHandlerReturnsEmpty() {
        var registry = new BuiltInToolRegistry(List.of());

        assertThat(registry.handler("anything")).isEmpty();
    }

    @Test
    void singleHandlerIsRegistered() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThat(registry.handler("remember")).isPresent();
        assertThat(registry.size()).isEqualTo(1);
    }

    @Test
    void handlerLookupReturnsCorrectHandler() {
        var h1 = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var h2 = stubHandler("search_knowledge",
                ToolExecutionType.RESULT_BACK);
        var registry = new BuiltInToolRegistry(List.of(h1, h2));

        assertThat(registry.handler("remember").get().toolName())
                .isEqualTo("remember");
        assertThat(registry.handler("search_knowledge").get().toolName())
                .isEqualTo("search_knowledge");
    }

    @Test
    void unknownHandlerReturnsEmpty() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThat(registry.handler("unknown_tool")).isEmpty();
    }

    @Test
    void toolDefinitionsMatchHandlers() {
        var h1 = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var h2 = stubHandler("forget",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(h1, h2));

        List<ToolDefinition> defs = registry.toolDefinitions();

        assertThat(defs).hasSize(2);
        assertThat(defs).extracting(ToolDefinition::name)
                .containsExactly("remember", "forget");
    }

    @Test
    void toolDefinitionsAreImmutable() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThatThrownBy(() ->
                registry.toolDefinitions().add(
                        new ToolDefinition("x", "x", "{}")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void duplicateNameThrowsException() {
        var h1 = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var h2 = stubHandler("remember",
                ToolExecutionType.RESULT_BACK);

        assertThatThrownBy(() ->
                new BuiltInToolRegistry(List.of(h1, h2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate")
                .hasMessageContaining("remember");
    }

    @Test
    void isRegisteredReturnsTrueForKnown() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThat(registry.isRegistered("remember")).isTrue();
    }

    @Test
    void isRegisteredReturnsFalseForUnknown() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThat(registry.isRegistered("unknown")).isFalse();
    }

    @Test
    void multipleHandlersAllAccessible() {
        var h1 = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var h2 = stubHandler("forget",
                ToolExecutionType.SIDE_EFFECT);
        var h3 = stubHandler("search_knowledge",
                ToolExecutionType.RESULT_BACK);
        var h4 = stubHandler("execute_code",
                ToolExecutionType.RESULT_BACK);
        var registry = new BuiltInToolRegistry(
                List.of(h1, h2, h3, h4));

        assertThat(registry.size()).isEqualTo(4);
        assertThat(registry.handler("remember")).isPresent();
        assertThat(registry.handler("forget")).isPresent();
        assertThat(registry.handler("search_knowledge")).isPresent();
        assertThat(registry.handler("execute_code")).isPresent();
    }

    @Test
    void nullToolNameLookupReturnsEmpty() {
        var handler = stubHandler("remember",
                ToolExecutionType.SIDE_EFFECT);
        var registry = new BuiltInToolRegistry(List.of(handler));

        assertThat(registry.handler(null)).isEmpty();
    }
}
