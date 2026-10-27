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

import org.junit.jupiter.api.Test;

class BudgetPlannerTest {

    private static final int TOTAL_DROPPABLE_DEMAND = 15_300;

    private ContextEngineProperties defaultProps() {
        return new ContextEngineProperties(
                true,
                ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET,
                ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET,
                ContextEngineProperties.DEFAULT_RECENT_HISTORY_TURN_LIMIT,
                ContextEngineProperties.DEFAULT_REFERENCED_TURNS_LIMIT,
                ContextEngineProperties.DEFAULT_SOFT_THRESHOLD,
                ContextEngineProperties.DEFAULT_HARD_THRESHOLD,
                ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD,
                ContextEngineProperties.DEFAULT_MIN_CHAT_SNIPPET_SCORE,
                ContextEngineProperties.DEFAULT_MIN_KNOWLEDGE_SCORE,
                ContextEngineProperties.DEFAULT_MIN_DURABLE_MEMORY_SCORE,
                ContextEngineProperties.DEFAULT_IMAGE_TOKEN_ESTIMATE,
                true, 2000,
                ContextEngineProperties.DEFAULT_TELEMETRY_MAX_RECORDS,
                ContextEngineProperties.DEFAULT_TELEMETRY_MAX_AGE_SECONDS);
    }

    private ContextEngineProperties propsWithBudget(int total) {
        return new ContextEngineProperties(
                true, total,
                ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET,
                ContextEngineProperties.DEFAULT_RECENT_HISTORY_TURN_LIMIT,
                ContextEngineProperties.DEFAULT_REFERENCED_TURNS_LIMIT,
                ContextEngineProperties.DEFAULT_SOFT_THRESHOLD,
                ContextEngineProperties.DEFAULT_HARD_THRESHOLD,
                ContextEngineProperties.DEFAULT_EMERGENCY_THRESHOLD,
                ContextEngineProperties.DEFAULT_MIN_CHAT_SNIPPET_SCORE,
                ContextEngineProperties.DEFAULT_MIN_KNOWLEDGE_SCORE,
                ContextEngineProperties.DEFAULT_MIN_DURABLE_MEMORY_SCORE,
                ContextEngineProperties.DEFAULT_IMAGE_TOKEN_ESTIMATE,
                true, 2000,
                ContextEngineProperties.DEFAULT_TELEMETRY_MAX_RECORDS,
                ContextEngineProperties.DEFAULT_TELEMETRY_MAX_AGE_SECONDS);
    }

    @Test
    void normalModeWhenPressureBelowSoftThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200);

        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void normalModeAllocatesDefaultBudgets() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200);

        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(ContentClass.RECENT_RAW_HISTORY.defaultBudgetTokens());
        assertThat(plan.allocationFor(ContentClass.DURABLE_USER_FACTS))
                .isEqualTo(ContentClass.DURABLE_USER_FACTS.defaultBudgetTokens());
        assertThat(plan.allocationFor(ContentClass.RETRIEVED_KNOWLEDGE))
                .isEqualTo(ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens());
    }

    @Test
    void toolDescriptionsGetExactMeasuredTokens() {
        var planner = new BudgetPlanner(defaultProps());
        int toolTokens = 1500;
        BudgetPlan plan = planner.plan(500, toolTokens);

        assertThat(plan.allocationFor(ContentClass.TOOL_DESCRIPTIONS))
                .isEqualTo(toolTokens);
    }

    @Test
    void softCompressionReducesRetrievalClasses() {
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.75);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.SOFT_COMPRESSION);

        int expectedReduced = (int) Math.floor(
                ContentClass.CONDENSED_HISTORY.defaultBudgetTokens()
                        * BudgetPlanner.SOFT_REDUCTION_FACTOR);
        assertThat(plan.allocationFor(ContentClass.CONDENSED_HISTORY))
                .isEqualTo(expectedReduced);
        assertThat(plan.allocationFor(ContentClass.PRIOR_EXCERPTS))
                .isEqualTo((int) Math.floor(
                        ContentClass.PRIOR_EXCERPTS.defaultBudgetTokens()
                                * BudgetPlanner.SOFT_REDUCTION_FACTOR));
        assertThat(plan.allocationFor(ContentClass.RETRIEVED_KNOWLEDGE))
                .isEqualTo((int) Math.floor(
                        ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens()
                                * BudgetPlanner.SOFT_REDUCTION_FACTOR));
    }

    @Test
    void softCompressionPreservesNonRetrievalClasses() {
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.78);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.SOFT_COMPRESSION);

        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(ContentClass.RECENT_RAW_HISTORY.defaultBudgetTokens());
        assertThat(plan.allocationFor(ContentClass.DURABLE_USER_FACTS))
                .isEqualTo(ContentClass.DURABLE_USER_FACTS.defaultBudgetTokens());
        assertThat(plan.allocationFor(ContentClass.REFERENCED_TURNS))
                .isEqualTo(ContentClass.REFERENCED_TURNS.defaultBudgetTokens());
    }

    @Test
    void hardCompressionReducesAllDroppableClasses() {
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.92);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.HARD_COMPRESSION);

        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass().droppable()) {
                int expected = (int) Math.floor(
                        cb.contentClass().defaultBudgetTokens()
                                * BudgetPlanner.HARD_REDUCTION_FACTOR);
                assertThat(cb.allocatedTokens())
                        .as(cb.contentClass().name())
                        .isEqualTo(expected);
            }
        }
    }

    @Test
    void hardCompressionTotalFitsWithinBudget() {
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.92);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        int totalAllocated = plan.allocations().stream()
                .filter(b -> b.contentClass().droppable())
                .mapToInt(ClassBudget::allocatedTokens).sum();

        assertThat(totalAllocated).isLessThanOrEqualTo(available);
    }

    @Test
    void emergencyModeZerosAllExceptRecentHistory() {
        var planner = new BudgetPlanner(propsWithBudget(5000));
        BudgetPlan plan = planner.plan(500, 200);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);

        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass() == ContentClass.RECENT_RAW_HISTORY) {
                assertThat(cb.allocatedTokens()).isGreaterThan(0);
            } else if (cb.contentClass().droppable()) {
                assertThat(cb.allocatedTokens()).isZero();
            }
        }
    }

    @Test
    void emergencyReserveDoesNotExceedAvailable() {
        var planner = new BudgetPlanner(propsWithBudget(4800));
        BudgetPlan plan = planner.plan(400, 100);

        int reserve = plan.allocationFor(
                ContentClass.RECENT_RAW_HISTORY);
        int available = 4800 - 4096 - 400 - 100;
        assertThat(reserve).isLessThanOrEqualTo(
                Math.max(0, available));
    }

    @Test
    void emergencyRecentHistoryReserveValue() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(123_400, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);
        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isLessThanOrEqualTo(
                        BudgetPlanner.EMERGENCY_RECENT_HISTORY_RESERVE);
    }

    @Test
    void zeroAvailableBudgetTriggersEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                1000, 0);
        assertThat(mode).isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void negativeAvailableBudgetTriggersEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                1000, -100);
        assertThat(mode).isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void pressureModeAtExactSoftThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                70, 100);
        assertThat(mode).isEqualTo(PressureMode.SOFT_COMPRESSION);
    }

    @Test
    void pressureModeBelowSoftThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                69, 100);
        assertThat(mode).isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void pressureModeAtExactHardThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                85, 100);
        assertThat(mode).isEqualTo(PressureMode.HARD_COMPRESSION);
    }

    @Test
    void pressureModeAtExactEmergencyThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                95, 100);
        assertThat(mode).isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void pressureModeBetweenHardAndEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                90, 100);
        assertThat(mode).isEqualTo(PressureMode.HARD_COMPRESSION);
    }

    @Test
    void toolDescriptionPreDeductionReducesAvailable() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan withoutTools = planner.plan(500, 0);
        BudgetPlan withTools = planner.plan(500, 5000);

        assertThat(withTools.allocationFor(
                ContentClass.TOOL_DESCRIPTIONS)).isEqualTo(5000);
        assertThat(withoutTools.allocationFor(
                ContentClass.TOOL_DESCRIPTIONS)).isZero();
    }

    @Test
    void nonDroppableCostRecordedInPlan() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(750, 100);
        assertThat(plan.nonDroppableCost()).isEqualTo(750);
    }

    @Test
    void totalAvailableTokensInPlan() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200);
        int expected = ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET
                - ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET;
        assertThat(plan.totalAvailableTokens()).isEqualTo(expected);
    }

    @Test
    void allDroppableClassesHaveAllocations() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 0);

        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                boolean found = plan.allocations().stream()
                        .anyMatch(b -> b.contentClass() == cc);
                assertThat(found)
                        .as("Allocation for " + cc)
                        .isTrue();
            }
        }
    }

    @Test
    void reducedFlagSetWhenBelowDefault() {
        var planner = new BudgetPlanner(propsWithBudget(5000));
        BudgetPlan plan = planner.plan(500, 0);

        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass().droppable()
                    && cb.allocatedTokens()
                    < cb.contentClass().defaultBudgetTokens()) {
                assertThat(cb.reduced()).isTrue();
            }
        }
    }

    @Test
    void normalModeReducedFlagFalse() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 0);

        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass().droppable()) {
                assertThat(cb.reduced())
                        .as(cb.contentClass() + " should not be reduced")
                        .isFalse();
            }
        }
    }

    @Test
    void hugeNonDroppableCostTriggersEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(200_000, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);
        assertThat(plan.allocationFor(
                ContentClass.RECENT_RAW_HISTORY))
                .isZero();
    }

    @Test
    void budgetPlanAllocationForMissingClassReturnsZero() {
        BudgetPlan plan = new BudgetPlan(
                java.util.List.of(), PressureMode.NORMAL, 100, 0);
        assertThat(plan.allocationFor(
                ContentClass.BASE_INSTRUCTIONS)).isZero();
    }

    @Test
    void totalDroppableDemandMatchesExpected() {
        int sum = 0;
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                sum += cc.defaultBudgetTokens();
            }
        }
        assertThat(sum).isEqualTo(TOTAL_DROPPABLE_DEMAND);
    }

    @Test
    void hardCompressionDoesNotReduceNonDroppableInList() {
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.90);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        for (ClassBudget cb : plan.allocations()) {
            if (!cb.contentClass().droppable()
                    && cb.contentClass()
                    != ContentClass.TOOL_DESCRIPTIONS) {
                assertThat(cb.allocatedTokens()).isZero();
            }
        }
    }

    // ── 4-arg plan() with explicit budget ─────────────

    @Test
    void fourArgPlanUsesExplicitBudget() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096);

        assertThat(plan.totalAvailableTokens())
                .isEqualTo(128_000 - 4096);
        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void fourArgPlanOverridesPropertiesBudget() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200,
                8_000, 2000);

        assertThat(plan.totalAvailableTokens())
                .isEqualTo(8_000 - 2000);
    }

    @Test
    void fourArgPlanSmallBudgetTriggersEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200,
                5_000, 4096);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void fourArgPlanTightBudgetTriggersCompression() {
        var planner = new BudgetPlanner(defaultProps());
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.78);
        int totalBudget = available + 500 + 200 + 4096;
        BudgetPlan plan = planner.plan(500, 200,
                totalBudget, 4096);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.SOFT_COMPRESSION);
    }

    @Test
    void twoArgPlanDelegatesToFourArg() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan twoArg = planner.plan(500, 200);
        BudgetPlan fourArg = planner.plan(500, 200,
                ContextEngineProperties.DEFAULT_TOTAL_CONTEXT_BUDGET,
                ContextEngineProperties.DEFAULT_RESERVED_OUTPUT_BUDGET);

        assertThat(twoArg.pressureMode())
                .isEqualTo(fourArg.pressureMode());
        assertThat(twoArg.totalAvailableTokens())
                .isEqualTo(fourArg.totalAvailableTokens());
        assertThat(twoArg.nonDroppableCost())
                .isEqualTo(fourArg.nonDroppableCost());
        assertThat(twoArg.allocations())
                .isEqualTo(fourArg.allocations());
    }

    @Test
    void fourArgPlanNegativeEffectiveBudgetClampedToZero() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(0, 0,
                1000, 5000);

        assertThat(plan.totalAvailableTokens()).isZero();
        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void fourArgPlanReservedExceedsTotalGivesEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(100, 50,
                2000, 10_000);

        assertThat(plan.totalAvailableTokens()).isZero();
        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.EMERGENCY);

        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass() == ContentClass.RECENT_RAW_HISTORY) {
                assertThat(cb.allocatedTokens()).isZero();
            } else if (cb.contentClass().droppable()) {
                assertThat(cb.allocatedTokens()).isZero();
            }
        }
    }
}
