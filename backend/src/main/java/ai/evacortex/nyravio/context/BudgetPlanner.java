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

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BudgetPlanner {

    static final double SOFT_REDUCTION_FACTOR = 0.7;
    static final double HARD_REDUCTION_FACTOR = 0.5;
    static final int EMERGENCY_RECENT_HISTORY_RESERVE = 600;

    private static final Set<ContentClass> RETRIEVAL_CLASSES = Set.of(
            ContentClass.CONDENSED_HISTORY,
            ContentClass.PRIOR_EXCERPTS,
            ContentClass.RETRIEVED_KNOWLEDGE);

    private final ContextEngineProperties properties;

    public BudgetPlanner(ContextEngineProperties properties) {
        this.properties = properties;
    }

    public BudgetPlan plan(int nonDroppableCost,
                           int toolDescriptionTokens) {
        return plan(nonDroppableCost, toolDescriptionTokens,
                properties.totalContextBudget(),
                properties.reservedOutputBudget());
    }

    public BudgetPlan plan(int nonDroppableCost,
                           int toolDescriptionTokens,
                           int totalContextBudget,
                           int reservedOutputBudget) {
        return plan(nonDroppableCost, toolDescriptionTokens,
                totalContextBudget, reservedOutputBudget, null);
    }

    /**
     * Plans budget allocation for the given applicable content classes.
     *
     * @param applicableClasses classes that have actual content or providers;
     *                          null means all droppable classes (backward compat)
     */
    public BudgetPlan plan(int nonDroppableCost,
                           int toolDescriptionTokens,
                           int totalContextBudget,
                           int reservedOutputBudget,
                           Set<ContentClass> applicableClasses) {
        int effectiveBudget = Math.max(0,
                totalContextBudget - reservedOutputBudget);
        int availableForClasses = Math.max(0,
                effectiveBudget - nonDroppableCost - toolDescriptionTokens);

        Set<ContentClass> applicable = applicableClasses != null
                ? applicableClasses
                : EnumSet.copyOf(droppableSet());

        int applicableDemand = applicableDemand(applicable);
        PressureMode mode = determinePressureMode(
                applicableDemand, availableForClasses);

        Map<ContentClass, Integer> allocations =
                allocateByMode(mode, availableForClasses, applicable);

        allocations.put(ContentClass.TOOL_DESCRIPTIONS,
                toolDescriptionTokens);

        List<ClassBudget> budgetList = new ArrayList<>();
        for (ContentClass cc : ContentClass.values()) {
            if (!cc.droppable()
                    && cc != ContentClass.TOOL_DESCRIPTIONS) {
                continue;
            }
            int allocated = allocations.getOrDefault(cc, 0);
            boolean reduced = cc.droppable()
                    && allocated < cc.defaultBudgetTokens();
            budgetList.add(new ClassBudget(cc, allocated, reduced));
        }

        return new BudgetPlan(List.copyOf(budgetList), mode,
                effectiveBudget, nonDroppableCost);
    }

    PressureMode determinePressureMode(int totalDemand,
                                       int availableBudget) {
        if (availableBudget <= 0) {
            return PressureMode.EMERGENCY;
        }
        double pressure = (double) totalDemand / availableBudget;

        // Strictly greater than — exact threshold stays in lower mode
        if (pressure > properties.emergencyThreshold()) {
            return PressureMode.EMERGENCY;
        }
        if (pressure > properties.hardCompressionThreshold()) {
            return PressureMode.HARD_COMPRESSION;
        }
        if (pressure > properties.softCompressionThreshold()) {
            return PressureMode.SOFT_COMPRESSION;
        }
        return PressureMode.NORMAL;
    }

    private Map<ContentClass, Integer> allocateByMode(
            PressureMode mode, int availableForClasses,
            Set<ContentClass> applicable) {
        Map<ContentClass, Integer> alloc =
                new EnumMap<>(ContentClass.class);

        switch (mode) {
            case NORMAL ->
                    allocateSequential(alloc, availableForClasses, applicable);
            case SOFT_COMPRESSION ->
                    allocateSoftCompression(alloc, availableForClasses, applicable);
            case HARD_COMPRESSION ->
                    allocateHardCompression(alloc, availableForClasses, applicable);
            case EMERGENCY ->
                    allocateEmergency(alloc, availableForClasses, applicable);
        }

        return alloc;
    }

    /**
     * Phase-2 sequential allocation: iterate by stability descending (most stable first),
     * each class gets min(target, hardCap, remaining). Total never exceeds available.
     * Then expand applicable classes toward hard cap with remaining budget.
     */
    private void allocateSequential(Map<ContentClass, Integer> alloc,
                                    int available,
                                    Set<ContentClass> applicable) {
        int remaining = available;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            if (!applicable.contains(cc)) {
                alloc.put(cc, 0);
                continue;
            }
            int target = cc.defaultBudgetTokens();
            int capped = capAllocation(cc, target);
            int granted = Math.min(capped, remaining);
            alloc.put(cc, granted);
            remaining -= granted;
        }
    }

    private void allocateSoftCompression(
            Map<ContentClass, Integer> alloc, int available,
            Set<ContentClass> applicable) {
        int remaining = available;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            if (!applicable.contains(cc)) {
                alloc.put(cc, 0);
                continue;
            }
            int target;
            if (RETRIEVAL_CLASSES.contains(cc)) {
                target = (int) Math.floor(
                        cc.defaultBudgetTokens() * SOFT_REDUCTION_FACTOR);
            } else {
                target = cc.defaultBudgetTokens();
            }
            int capped = capAllocation(cc, target);
            int granted = Math.min(capped, remaining);
            alloc.put(cc, granted);
            remaining -= granted;
        }
    }

    /**
     * Hard compression: apply HARD_REDUCTION_FACTOR to all droppable classes,
     * then cascade from least stable if still over budget.
     * Sequential allocation bounded by available, most stable first.
     */
    private void allocateHardCompression(
            Map<ContentClass, Integer> alloc, int available,
            Set<ContentClass> applicable) {
        // Compute reduced targets for all applicable classes
        Map<ContentClass, Integer> targets = new EnumMap<>(ContentClass.class);
        int totalTarget = 0;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            if (!applicable.contains(cc)) {
                targets.put(cc, 0);
                continue;
            }
            int reduced = (int) Math.floor(
                    cc.defaultBudgetTokens() * HARD_REDUCTION_FACTOR);
            int capped = capAllocation(cc, reduced);
            targets.put(cc, capped);
            totalTarget += capped;
        }

        // If still over budget, cascade further from least stable
        int excess = totalTarget - available;
        if (excess > 0) {
            for (ContentClass cc : ContentClass.droppableSortedByStabilityAsc()) {
                if (!applicable.contains(cc) || excess <= 0) {
                    continue;
                }
                int current = targets.get(cc);
                if (current > 0) {
                    int cut = Math.min(current, excess);
                    targets.put(cc, current - cut);
                    excess -= cut;
                }
            }
        }

        // Sequential allocation bounded by remaining budget
        int remaining = available;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            int target = targets.getOrDefault(cc, 0);
            int granted = Math.min(target, remaining);
            alloc.put(cc, granted);
            remaining -= granted;
        }
    }

    private void allocateEmergency(
            Map<ContentClass, Integer> alloc,
            int availableForClasses,
            Set<ContentClass> applicable) {
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                alloc.put(cc, 0);
            }
        }
        if (applicable.contains(ContentClass.RECENT_RAW_HISTORY)) {
            int reserve = Math.min(
                    EMERGENCY_RECENT_HISTORY_RESERVE,
                    availableForClasses);
            alloc.put(ContentClass.RECENT_RAW_HISTORY,
                    Math.max(0, reserve));
        }
    }

    /** Sum of default budgets for applicable droppable classes only. */
    private int applicableDemand(Set<ContentClass> applicable) {
        int total = 0;
        for (ContentClass cc : applicable) {
            if (cc.droppable()) {
                total += cc.defaultBudgetTokens();
            }
        }
        return total;
    }

    /** Apply hard cap if the class defines one (hardCapTokens > 0). */
    private int capAllocation(ContentClass cc, int target) {
        int cap = cc.hardCapTokens();
        if (cap > 0) {
            return Math.min(target, cap);
        }
        return target;
    }

    private static Set<ContentClass> droppableSet() {
        EnumSet<ContentClass> set = EnumSet.noneOf(ContentClass.class);
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                set.add(cc);
            }
        }
        return set;
    }
}
