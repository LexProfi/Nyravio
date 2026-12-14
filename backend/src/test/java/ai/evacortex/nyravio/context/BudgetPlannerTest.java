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

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BudgetPlannerTest {

    /** Sum of defaultBudgetTokens for all droppable classes. */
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

    // ── NORMAL mode ────────────────────────────────────────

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

    // ── SOFT compression ───────────────────────────────────

    @Test
    void softCompressionReducesRetrievalClasses() {
        // Pressure just above soft threshold (0.70): demand/available > 0.70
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

    // ── HARD compression ───────────────────────────────────

    @Test
    void hardCompressionCascadesFromLeastStable() {
        // Pressure between hard (0.85) and emergency (0.95)
        int available = (int) (TOTAL_DROPPABLE_DEMAND / 0.90);
        int nonDroppable = 128_000 - 4096 - available;
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(nonDroppable, 0);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.HARD_COMPRESSION);

        // Total allocation must fit within available budget
        int totalAllocated = plan.allocations().stream()
                .filter(b -> b.contentClass().droppable())
                .mapToInt(ClassBudget::allocatedTokens).sum();
        assertThat(totalAllocated).isLessThanOrEqualTo(available);

        // Least stable classes should be reduced more than most stable
        // CONDENSED_HISTORY (stability 11, least stable) should be reduced
        int condensedAlloc = plan.allocationFor(ContentClass.CONDENSED_HISTORY);
        int condensedDefault = ContentClass.CONDENSED_HISTORY.defaultBudgetTokens();
        assertThat(condensedAlloc).isLessThan(condensedDefault);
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

    // ── EMERGENCY mode ─────────────────────────────────────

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

    // ── Pressure mode thresholds (strictly greater than) ──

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
    void pressureModeAtExactSoftThresholdStaysNormal() {
        var planner = new BudgetPlanner(defaultProps());
        // 70/100 = 0.70 exactly → strictly greater than: stays NORMAL
        PressureMode mode = planner.determinePressureMode(
                70, 100);
        assertThat(mode).isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void pressureModeAboveSoftThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        // 71/100 = 0.71 > 0.70 → SOFT_COMPRESSION
        PressureMode mode = planner.determinePressureMode(
                71, 100);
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
    void pressureModeAtExactHardThresholdStaysSoft() {
        var planner = new BudgetPlanner(defaultProps());
        // 85/100 = 0.85 exactly → strictly greater than: stays SOFT
        PressureMode mode = planner.determinePressureMode(
                85, 100);
        assertThat(mode).isEqualTo(PressureMode.SOFT_COMPRESSION);
    }

    @Test
    void pressureModeAtExactEmergencyThresholdStaysHard() {
        var planner = new BudgetPlanner(defaultProps());
        // 95/100 = 0.95 exactly → strictly greater than: stays HARD
        PressureMode mode = planner.determinePressureMode(
                95, 100);
        assertThat(mode).isEqualTo(PressureMode.HARD_COMPRESSION);
    }

    @Test
    void pressureModeAboveEmergencyThreshold() {
        var planner = new BudgetPlanner(defaultProps());
        // 96/100 = 0.96 > 0.95 → EMERGENCY
        PressureMode mode = planner.determinePressureMode(
                96, 100);
        assertThat(mode).isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void pressureModeBetweenHardAndEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        PressureMode mode = planner.determinePressureMode(
                90, 100);
        assertThat(mode).isEqualTo(PressureMode.HARD_COMPRESSION);
    }

    // ── Tool descriptions and accounting ──────────────────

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

    // ── 4-arg plan() with explicit budget ─────────────────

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
        // Need demand/available > 0.70 (strictly gt)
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

    // ── Applicable classes filtering ──────────────────────

    @Test
    void applicableClassesFilterReducesPressure() {
        // With all 8 droppable classes: demand=15300
        // With only 2 small classes: demand is much less → NORMAL
        var planner = new BudgetPlanner(defaultProps());
        Set<ContentClass> smallSet = EnumSet.of(
                ContentClass.DURABLE_USER_FACTS,
                ContentClass.REFERENCED_TURNS);
        // Available budget = 128000 - 4096 - 500 - 200 = 123204
        // Demand = 500 + 1000 = 1500; pressure = 1500/123204 ≈ 0.012 → NORMAL
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, smallSet);

        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void applicableClassesAbsentClassesGetZero() {
        var planner = new BudgetPlanner(defaultProps());
        Set<ContentClass> smallSet = EnumSet.of(
                ContentClass.RECENT_RAW_HISTORY);
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, smallSet);

        // Only RECENT_RAW_HISTORY should have allocation
        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(ContentClass.RECENT_RAW_HISTORY.defaultBudgetTokens());
        assertThat(plan.allocationFor(ContentClass.DURABLE_USER_FACTS))
                .isZero();
        assertThat(plan.allocationFor(ContentClass.CONDENSED_HISTORY))
                .isZero();
    }

    @Test
    void emptyApplicableClassesNoPressure() {
        var planner = new BudgetPlanner(defaultProps());
        Set<ContentClass> empty = EnumSet.noneOf(ContentClass.class);
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, empty);

        // Zero demand → pressure=0 → NORMAL
        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
        for (ClassBudget cb : plan.allocations()) {
            if (cb.contentClass().droppable()) {
                assertThat(cb.allocatedTokens()).isZero();
            }
        }
    }

    @Test
    void smallModelNoArtificialEmergency() {
        // 8K model, short query: should NOT trigger emergency artificially
        // when only a few classes have content
        var planner = new BudgetPlanner(defaultProps());
        Set<ContentClass> applicable = EnumSet.of(
                ContentClass.RECENT_RAW_HISTORY,
                ContentClass.DURABLE_USER_FACTS);
        // 8K model, 1K output reserve, 300 system + 100 query
        BudgetPlan plan = planner.plan(400, 100,
                8_000, 1_000, applicable);

        // available = 8000 - 1000 - 400 - 100 = 6500
        // demand = 3000 + 500 = 3500; pressure = 3500/6500 ≈ 0.538 → NORMAL
        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
    }

    @Test
    void smallModelAllClassesTriggersCompression() {
        // Same 8K model but all classes present → real pressure
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(400, 100,
                8_000, 1_000, (Set<ContentClass>) null);

        // available = 8000 - 1000 - 400 - 100 = 6500
        // demand = 15300; pressure = 15300/6500 ≈ 2.35 → EMERGENCY
        assertThat(plan.pressureMode()).isEqualTo(PressureMode.EMERGENCY);
    }

    // ── Hard cap enforcement ──────────────────────────────

    @Test
    void hardCapsEnforced() {
        for (ContentClass cc : ContentClass.values()) {
            if (cc.hardCapTokens() > 0) {
                assertThat(cc.hardCapTokens())
                        .as(cc.name() + " hard cap >= default")
                        .isGreaterThanOrEqualTo(cc.defaultBudgetTokens());
            }
        }
    }

    @Test
    void allocationNeverExceedsHardCap() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200);

        for (ClassBudget cb : plan.allocations()) {
            int cap = cb.contentClass().hardCapTokens();
            if (cap > 0) {
                assertThat(cb.allocatedTokens())
                        .as(cb.contentClass().name())
                        .isLessThanOrEqualTo(cap);
            }
        }
    }

    // ── Sequential allocation bounded by remaining budget ─

    @Test
    void normalModeTotalDoesNotExceedAvailable() {
        var planner = new BudgetPlanner(defaultProps());
        BudgetPlan plan = planner.plan(500, 200);

        int available = 128_000 - 4096 - 500 - 200;
        int totalDroppable = plan.allocations().stream()
                .filter(b -> b.contentClass().droppable())
                .mapToInt(ClassBudget::allocatedTokens).sum();

        assertThat(totalDroppable).isLessThanOrEqualTo(available);
    }

    @Test
    void tightBudgetCapsAllocationsAtAvailable() {
        // Budget where total demand exceeds available even in NORMAL mode
        var planner = new BudgetPlanner(defaultProps());
        int available = 10_000;
        int totalBudget = available + 500 + 200 + 4096;
        BudgetPlan plan = planner.plan(500, 200,
                totalBudget, 4096);

        int totalDroppable = plan.allocations().stream()
                .filter(b -> b.contentClass().droppable())
                .mapToInt(ClassBudget::allocatedTokens).sum();

        assertThat(totalDroppable).isLessThanOrEqualTo(available);
    }

    // ── Stability ordering ────────────────────────────────

    @Test
    void droppableStabilityAscStartsWithLeastStable() {
        var list = ContentClass.droppableSortedByStabilityAsc();
        assertThat(list).isNotEmpty();
        // Stability rank 11 = CONDENSED_HISTORY is least stable
        assertThat(list.getFirst())
                .isEqualTo(ContentClass.CONDENSED_HISTORY);
    }

    @Test
    void droppableStabilityDescStartsWithMostStable() {
        var list = ContentClass.droppableSortedByStabilityDesc();
        assertThat(list).isNotEmpty();
        // Stability rank 4 = REFERENCED_TURNS is most stable droppable
        assertThat(list.getFirst())
                .isEqualTo(ContentClass.REFERENCED_TURNS);
    }

    // ── Reduction factor values ───────────────────────────

    @Test
    void softReductionFactorCorrect() {
        assertThat(BudgetPlanner.SOFT_REDUCTION_FACTOR).isEqualTo(0.7);
    }

    @Test
    void hardReductionFactorCorrect() {
        assertThat(BudgetPlanner.HARD_REDUCTION_FACTOR).isEqualTo(0.5);
    }

    @Test
    void emergencyReserveValueCorrect() {
        assertThat(BudgetPlanner.EMERGENCY_RECENT_HISTORY_RESERVE)
                .isEqualTo(600);
    }

    // ── Demand map overload tests ────────────────────

    @Test
    void demandMapDeterminesPressure() {
        var planner = new BudgetPlanner(defaultProps());
        // available = 128000-4096-500-200 = 123204
        // demand = 300 → pressure ≈ 0.002 → NORMAL
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        demand.put(ContentClass.RECENT_RAW_HISTORY, 300);
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, demand);

        assertThat(plan.pressureMode()).isEqualTo(PressureMode.NORMAL);
        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(300);
    }

    @Test
    void demandMapHighDemandTriggersEmergency() {
        var planner = new BudgetPlanner(defaultProps());
        // available = 7000 - 4096 - 500 - 200 = 2204
        // demand 120_000 capped at hardCap 6000
        // pressure = 6000 / 2204 ≈ 2.72 → EMERGENCY
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        demand.put(ContentClass.RECENT_RAW_HISTORY, 120_000);
        BudgetPlan plan = planner.plan(500, 200,
                7_000, 4096, demand);

        assertThat(plan.pressureMode()).isEqualTo(PressureMode.EMERGENCY);
    }

    @Test
    void hardCompressionCascadesLeastStableFirst() {
        // With demand map: least stable class reduced before most stable
        var planner = new BudgetPlanner(defaultProps());
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        demand.put(ContentClass.REFERENCED_TURNS, 2000);  // stability 4
        demand.put(ContentClass.RECENT_RAW_HISTORY, 3000); // stability 5
        demand.put(ContentClass.CONDENSED_HISTORY, 2000);  // stability 11
        // total = 7000
        // For hard mode: 7000/available > 0.85
        // available = 7000/0.90 ≈ 7778; budget = 7778+500+200+4096=12574
        BudgetPlan plan = planner.plan(500, 200,
                12_574, 4096, demand);

        assertThat(plan.pressureMode())
                .isEqualTo(PressureMode.HARD_COMPRESSION);

        // desiredTotal = floor(7000 * 0.5) = 3500
        // reductionNeeded = 7000 - 3500 = 3500
        // Cascade from least stable:
        // CONDENSED (stability 11): cut min(2000, 3500) = 2000, left = 1500
        // PRIOR (10): 0, skip
        // MULTIMODAL (9): 0, skip
        // TOOL_RES (8): 0, skip
        // RETRIEVED (7): 0, skip
        // DURABLE (6): 0, skip
        // RECENT_RAW (5): cut min(3000, 1500) = 1500, target = 1500
        // REFERENCED (4): untouched = 2000

        // Most stable (REFERENCED_TURNS) untouched
        assertThat(plan.allocationFor(ContentClass.REFERENCED_TURNS))
                .isEqualTo(2000);
        // Least stable (CONDENSED_HISTORY) fully cut
        assertThat(plan.allocationFor(ContentClass.CONDENSED_HISTORY))
                .isZero();
        // Middle stability (RECENT_RAW_HISTORY) partially reduced
        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(1500);
    }

    @Test
    void demandMapAbsentClassesGetZeroAllocation() {
        var planner = new BudgetPlanner(defaultProps());
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        demand.put(ContentClass.RECENT_RAW_HISTORY, 1000);
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, demand);

        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isEqualTo(1000);
        assertThat(plan.allocationFor(ContentClass.DURABLE_USER_FACTS))
                .isZero();
        assertThat(plan.allocationFor(ContentClass.CONDENSED_HISTORY))
                .isZero();
    }

    @Test
    void demandMapRespectsHardCaps() {
        var planner = new BudgetPlanner(defaultProps());
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        // Demand exceeds hard cap (6000 for RECENT_RAW_HISTORY)
        demand.put(ContentClass.RECENT_RAW_HISTORY, 10_000);
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, demand);

        assertThat(plan.allocationFor(ContentClass.RECENT_RAW_HISTORY))
                .isLessThanOrEqualTo(
                        ContentClass.RECENT_RAW_HISTORY.hardCapTokens());
    }

    @Test
    void excessDemandCappedAtHardCapForPressure() {
        // Demand far exceeds hard cap; pressure must be calculated
        // using capped demand, not raw demand.
        var planner = new BudgetPlanner(defaultProps());
        Map<ContentClass, Integer> demand = new EnumMap<>(ContentClass.class);
        // CONDENSED_HISTORY: hard cap 2000, demand 50_000
        demand.put(ContentClass.CONDENSED_HISTORY, 50_000);
        // RECENT_RAW_HISTORY: hard cap 6000, demand 50_000
        demand.put(ContentClass.RECENT_RAW_HISTORY, 50_000);

        // Available: 128_000 - 4096 - 500 - 200 = 123_204
        // Capped demand: 2000 + 6000 = 8000
        // Pressure: 8000 / 123_204 ≈ 0.065 → NORMAL
        // Without capping: 100_000 / 123_204 ≈ 0.81 → SOFT
        BudgetPlan plan = planner.plan(500, 200,
                128_000, 4096, demand);

        assertThat(plan.pressureMode())
                .as("capped demand should not trigger compression")
                .isEqualTo(PressureMode.NORMAL);
    }
}
