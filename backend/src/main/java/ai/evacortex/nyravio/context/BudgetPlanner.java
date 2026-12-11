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
                totalContextBudget, reservedOutputBudget,
                (Set<ContentClass>) null);
    }

    /**
     * Plans budget allocation for the given applicable content classes.
     * Converts the set to a demand map using default budgets and delegates.
     *
     * @param applicableClasses classes that have actual content or providers;
     *                          null means all droppable classes (backward compat)
     */
    public BudgetPlan plan(int nonDroppableCost,
                           int toolDescriptionTokens,
                           int totalContextBudget,
                           int reservedOutputBudget,
                           Set<ContentClass> applicableClasses) {
        Set<ContentClass> applicable = applicableClasses != null
                ? applicableClasses
                : EnumSet.copyOf(droppableSet());
        Map<ContentClass, Integer> demandMap =
                new EnumMap<>(ContentClass.class);
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                demandMap.put(cc, applicable.contains(cc)
                        ? cc.defaultBudgetTokens() : 0);
            }
        }
        return plan(nonDroppableCost, toolDescriptionTokens,
                totalContextBudget, reservedOutputBudget, demandMap);
    }

    /**
     * Plans budget allocation using measured demand per content class.
     *
     * @param demandMap measured token demand per droppable content class;
     *                  absent or zero entries receive no allocation
     */
    public BudgetPlan plan(int nonDroppableCost,
                           int toolDescriptionTokens,
                           int totalContextBudget,
                           int reservedOutputBudget,
                           Map<ContentClass, Integer> demandMap) {
        int effectiveBudget = Math.max(0,
                totalContextBudget - reservedOutputBudget);
        int availableForClasses = Math.max(0,
                effectiveBudget - nonDroppableCost - toolDescriptionTokens);

        int totalDemand = 0;
        for (var entry : demandMap.entrySet()) {
            if (entry.getKey().droppable()) {
                int demand = entry.getValue();
                // Cap at hard cap so excess old history does not
                // inflate pressure beyond what can be allocated.
                int hardCap = entry.getKey().hardCapTokens();
                if (hardCap > 0) {
                    demand = Math.min(demand, hardCap);
                }
                totalDemand += demand;
            }
        }
        PressureMode mode = determinePressureMode(
                totalDemand, availableForClasses);

        Map<ContentClass, Integer> allocations =
                allocateByMode(mode, availableForClasses, demandMap);

        allocations.put(ContentClass.TOOL_DESCRIPTIONS,
                toolDescriptionTokens);

        List<ClassBudget> budgetList = new ArrayList<>();
        for (ContentClass cc : ContentClass.values()) {
            if (!cc.droppable()
                    && cc != ContentClass.TOOL_DESCRIPTIONS) {
                continue;
            }
            int allocated = allocations.getOrDefault(cc, 0);
            int demand = demandMap.getOrDefault(cc,
                    cc.defaultBudgetTokens());
            boolean reduced = cc.droppable()
                    && allocated < demand;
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
            Map<ContentClass, Integer> demandMap) {
        Map<ContentClass, Integer> alloc =
                new EnumMap<>(ContentClass.class);

        switch (mode) {
            case NORMAL ->
                    allocateSequential(alloc, availableForClasses, demandMap);
            case SOFT_COMPRESSION ->
                    allocateSoftCompression(alloc, availableForClasses, demandMap);
            case HARD_COMPRESSION ->
                    allocateHardCompression(alloc, availableForClasses, demandMap);
            case EMERGENCY ->
                    allocateEmergency(alloc, availableForClasses, demandMap);
        }

        return alloc;
    }

    /**
     * Sequential allocation: iterate by stability descending (most stable first),
     * each class gets min(demand, hardCap, remaining). Total never exceeds available.
     */
    private void allocateSequential(Map<ContentClass, Integer> alloc,
                                    int available,
                                    Map<ContentClass, Integer> demandMap) {
        int remaining = available;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            int demand = demandMap.getOrDefault(cc, 0);
            if (demand <= 0) {
                alloc.put(cc, 0);
                continue;
            }
            int capped = capAllocation(cc, demand);
            int granted = Math.min(capped, remaining);
            alloc.put(cc, granted);
            remaining -= granted;
        }
    }

    private void allocateSoftCompression(
            Map<ContentClass, Integer> alloc, int available,
            Map<ContentClass, Integer> demandMap) {
        int remaining = available;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            int demand = demandMap.getOrDefault(cc, 0);
            if (demand <= 0) {
                alloc.put(cc, 0);
                continue;
            }
            int target;
            if (RETRIEVAL_CLASSES.contains(cc)) {
                target = (int) Math.floor(
                        demand * SOFT_REDUCTION_FACTOR);
            } else {
                target = demand;
            }
            int capped = capAllocation(cc, target);
            int granted = Math.min(capped, remaining);
            alloc.put(cc, granted);
            remaining -= granted;
        }
    }

    /**
     * Hard compression: sequential reduction from least stable.
     * Total target = floor(totalDemand × HARD_REDUCTION_FACTOR), capped by available.
     * Reduction cascades from least stable classes first; most stable classes
     * retain full demand until the reduction target is met.
     */
    private void allocateHardCompression(
            Map<ContentClass, Integer> alloc, int available,
            Map<ContentClass, Integer> demandMap) {
        // Initial targets from demand, capped by hard cap
        Map<ContentClass, Integer> targets =
                new EnumMap<>(ContentClass.class);
        int totalTarget = 0;
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            int demand = demandMap.getOrDefault(cc, 0);
            if (demand <= 0) {
                targets.put(cc, 0);
                continue;
            }
            int capped = capAllocation(cc, demand);
            targets.put(cc, capped);
            totalTarget += capped;
        }

        // Desired total: factor × demand, no more than available
        int desiredTotal = Math.min(
                (int) Math.floor(totalTarget * HARD_REDUCTION_FACTOR),
                available);
        int reductionNeeded = totalTarget - desiredTotal;

        // Sequential cascade from least stable
        if (reductionNeeded > 0) {
            for (ContentClass cc :
                    ContentClass.droppableSortedByStabilityAsc()) {
                if (reductionNeeded <= 0) {
                    break;
                }
                int current = targets.getOrDefault(cc, 0);
                if (current > 0) {
                    int cut = Math.min(current, reductionNeeded);
                    targets.put(cc, current - cut);
                    reductionNeeded -= cut;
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
            Map<ContentClass, Integer> demandMap) {
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                alloc.put(cc, 0);
            }
        }
        int demand = demandMap.getOrDefault(
                ContentClass.RECENT_RAW_HISTORY, 0);
        if (demand > 0) {
            int reserve = Math.min(
                    EMERGENCY_RECENT_HISTORY_RESERVE,
                    availableForClasses);
            alloc.put(ContentClass.RECENT_RAW_HISTORY,
                    Math.max(0, reserve));
        }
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
