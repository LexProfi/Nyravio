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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolBudgetEnforcerTest {

    private static ToolDefinition tool(String name,
                                       String description,
                                       String schema) {
        return new ToolDefinition(name, description, schema);
    }

    private static int estimateToolTokens(ToolDefinition tool) {
        return TokenEstimator.estimateToolDefinition(tool);
    }

    @Test
    void allToolsFitWithinBudget() {
        var tools = List.of(
                tool("search", "Search items", "{}"),
                tool("read", "Read file", "{}"));
        int totalTokens = TokenEstimator.estimateToolDefinitions(tools);

        var result = ToolBudgetEnforcer.enforce(tools, totalTokens);

        assertThat(result.includedTools()).hasSize(2);
        assertThat(result.excludedToolNames()).isEmpty();
        assertThat(result.totalTokens()).isEqualTo(totalTokens);
    }

    @Test
    void allToolsFitWithinLargerBudget() {
        var tools = List.of(
                tool("search", "Search items", "{}"),
                tool("read", "Read file", "{}"));

        var result = ToolBudgetEnforcer.enforce(tools, 100_000);

        assertThat(result.includedTools()).hasSize(2);
        assertThat(result.excludedToolNames()).isEmpty();
    }

    @Test
    void excessToolsExcluded() {
        var small = tool("a", "Small", "{}");
        var large = tool("bigTool",
                "A very long description that takes many tokens "
                        + "to encode in the context window budget",
                "{\"type\":\"object\",\"properties\":"
                        + "{\"query\":{\"type\":\"string\"}}}");
        var tools = List.of(small, large);

        int smallCost = estimateToolTokens(small);

        var result = ToolBudgetEnforcer.enforce(tools, smallCost);

        assertThat(result.includedTools()).hasSize(1);
        assertThat(result.includedTools().getFirst().name())
                .isEqualTo("a");
        assertThat(result.excludedToolNames())
                .containsExactly("bigTool");
        assertThat(result.totalTokens()).isEqualTo(smallCost);
    }

    @Test
    void allToolsExcludedWhenBudgetZero() {
        var tools = List.of(
                tool("search", "Search", "{}"),
                tool("read", "Read", "{}"));

        var result = ToolBudgetEnforcer.enforce(tools, 0);

        assertThat(result.includedTools()).isEmpty();
        assertThat(result.excludedToolNames())
                .containsExactly("search", "read");
        assertThat(result.totalTokens()).isZero();
    }

    @Test
    void nullToolListReturnsEmpty() {
        var result = ToolBudgetEnforcer.enforce(null, 1000);

        assertThat(result.includedTools()).isEmpty();
        assertThat(result.excludedToolNames()).isEmpty();
        assertThat(result.totalTokens()).isZero();
    }

    @Test
    void emptyToolListReturnsEmpty() {
        var result = ToolBudgetEnforcer.enforce(List.of(), 1000);

        assertThat(result.includedTools()).isEmpty();
        assertThat(result.excludedToolNames()).isEmpty();
        assertThat(result.totalTokens()).isZero();
    }

    @Test
    void exactBudgetBoundaryIncludesTool() {
        var tool = tool("search", "Search items", "{}");
        int exactCost = estimateToolTokens(tool);

        var result = ToolBudgetEnforcer.enforce(
                List.of(tool), exactCost);

        assertThat(result.includedTools()).hasSize(1);
        assertThat(result.excludedToolNames()).isEmpty();
    }

    @Test
    void oneTokenBelowBoundaryExcludesTool() {
        var tool = tool("search", "Search items", "{}");
        int exactCost = estimateToolTokens(tool);

        var result = ToolBudgetEnforcer.enforce(
                List.of(tool), exactCost - 1);

        assertThat(result.includedTools()).isEmpty();
        assertThat(result.excludedToolNames())
                .containsExactly("search");
    }

    @Test
    void orderPreservedForIncludedTools() {
        var t1 = tool("alpha", "A", "{}");
        var t2 = tool("beta", "B", "{}");
        var t3 = tool("gamma", "C", "{}");
        int budgetForTwo = estimateToolTokens(t1)
                + estimateToolTokens(t2);

        var result = ToolBudgetEnforcer.enforce(
                List.of(t1, t2, t3), budgetForTwo);

        assertThat(result.includedTools())
                .extracting(ToolDefinition::name)
                .containsExactly("alpha", "beta");
        assertThat(result.excludedToolNames())
                .containsExactly("gamma");
    }

    @Test
    void excludedNamesPreserveOrder() {
        var t1 = tool("first", "X", "{}");
        var t2 = tool("second", "X", "{}");
        var t3 = tool("third", "X", "{}");

        var result = ToolBudgetEnforcer.enforce(
                List.of(t1, t2, t3), 0);

        assertThat(result.excludedToolNames())
                .containsExactly("first", "second", "third");
    }

    @Test
    void resultListsAreImmutable() {
        var tools = List.of(
                tool("a", "A", "{}"),
                tool("b", "B", "{}"));
        int budgetForOne = estimateToolTokens(tools.getFirst());

        var result = ToolBudgetEnforcer.enforce(tools, budgetForOne);

        assertThat(result.includedTools()).isUnmodifiable();
        assertThat(result.excludedToolNames()).isUnmodifiable();
    }

    @Test
    void singleToolWithinBudget() {
        var tool = tool("only", "Only tool", "{}");
        int cost = estimateToolTokens(tool);

        var result = ToolBudgetEnforcer.enforce(
                List.of(tool), cost + 100);

        assertThat(result.includedTools()).hasSize(1);
        assertThat(result.excludedToolNames()).isEmpty();
        assertThat(result.totalTokens()).isEqualTo(cost);
    }

    @Test
    void totalTokensMatchesSumOfIncludedTools() {
        var t1 = tool("alpha", "Tool alpha desc", "{\"a\":1}");
        var t2 = tool("beta", "Tool beta desc", "{\"b\":2}");
        var t3 = tool("gamma", "Tool gamma desc", "{\"c\":3}");
        int budgetForTwo = estimateToolTokens(t1)
                + estimateToolTokens(t2);

        var result = ToolBudgetEnforcer.enforce(
                List.of(t1, t2, t3), budgetForTwo);

        int expectedTotal = estimateToolTokens(t1)
                + estimateToolTokens(t2);
        assertThat(result.totalTokens()).isEqualTo(expectedTotal);
    }

    @Test
    void omittedParametersReserveTheObjectSchemaSentOnTheWire() {
        var tool = tool(null, null, null);
        String schema = "{\"type\":\"object\"}";
        int cost = TokenEstimator.TOOL_OVERHEAD + TokenEstimator.estimate(schema);
        assertThat(tool.parametersSchema()).isEqualTo(schema);
        var result = ToolBudgetEnforcer.enforce(List.of(tool), cost);
        assertThat(result.includedTools()).containsExactly(tool);
        assertThat(result.totalTokens()).isEqualTo(cost);
        var named = tool("lookup", null, null);
        int below = cost + TokenEstimator.estimate(named.name()) - 1;
        assertThat(ToolBudgetEnforcer.enforce(List.of(named), below).includedTools()).isEmpty();
    }

    @Test
    void toolWithEmptyFieldsHandledGracefully() {
        var tool = tool("", "", "");

        var result = ToolBudgetEnforcer.enforce(
                List.of(tool), 100);

        assertThat(result.includedTools()).hasSize(1);
        assertThat(result.totalTokens())
                .isEqualTo(TokenEstimator.TOOL_OVERHEAD);
    }

    @Test
    void manyToolsPartiallyIncluded() {
        var tools = new java.util.ArrayList<ToolDefinition>();
        for (int i = 0; i < 50; i++) {
            tools.add(tool("tool_" + i, "Description " + i,
                    "{\"p\":" + i + "}"));
        }

        int budgetForTen = 0;
        for (int i = 0; i < 10; i++) {
            budgetForTen += estimateToolTokens(tools.get(i));
        }

        var result = ToolBudgetEnforcer.enforce(tools, budgetForTen);

        assertThat(result.includedTools()).hasSize(10);
        assertThat(result.excludedToolNames()).hasSize(40);
    }

    @Test
    void negativeBudgetExcludesAll() {
        var tools = List.of(
                tool("search", "Search", "{}"));

        var result = ToolBudgetEnforcer.enforce(tools, -1);

        assertThat(result.includedTools()).isEmpty();
        assertThat(result.excludedToolNames())
                .containsExactly("search");
        assertThat(result.totalTokens()).isZero();
    }

    @Test
    void allToolsFitWithinBudgetReportsTotalTokens() {
        var tools = List.of(
                tool("search", "Search items", "{}"),
                tool("read", "Read file", "{}"));
        int expected =
                TokenEstimator.estimateToolDefinitions(tools);

        var result = ToolBudgetEnforcer.enforce(
                tools, expected + 100);

        assertThat(result.totalTokens()).isEqualTo(expected);
    }

    @Test
    void dependentToolsCannotConsumeBudgetWithoutTheirPrerequisites() {
        var read = new ToolDefinition("read_conversation", "Read", "{}");
        var search = new ToolDefinition("search_conversations", "Find".repeat(100), "{}");
        var remember = new ToolDefinition("remember", "Store", "{}");
        var forget = new ToolDefinition("forget", "Remove", "{}");
        int limit = TokenEstimator.estimateToolDefinition(read);
        assertThat(ToolBudgetEnforcer.enforce(List.of(read, search), limit).includedTools()).isEmpty();
        assertThat(ToolBudgetEnforcer.enforce(List.of(read), limit, true).includedTools()).containsExactly(read);
        assertThat(ToolBudgetEnforcer.enforce(List.of(read, search), 2048).includedTools())
                .containsExactly(search, read);
        assertThat(ToolBudgetEnforcer.enforce(List.of(remember, forget), limit).includedTools()).isEmpty();
    }
}
