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
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BudgetPlanner {

    static final double SOFT_REDUCTION_FACTOR = 0.6;
    static final double HARD_REDUCTION_FACTOR = 0.3;
    static final int EMERGENCY_RECENT_HISTORY_RESERVE = 500;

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
        int effectiveBudget = Math.max(0,
                totalContextBudget - reservedOutputBudget);
        int availableForClasses = effectiveBudget
                - nonDroppableCost - toolDescriptionTokens;

        if (availableForClasses < 0) {
            availableForClasses = 0;
        }

        int totalDemand = totalDroppableDemand();
        PressureMode mode = determinePressureMode(
                totalDemand, availableForClasses);

        Map<ContentClass, Integer> allocations =
                allocateByMode(mode, availableForClasses);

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

        if (pressure >= properties.emergencyThreshold()) {
            return PressureMode.EMERGENCY;
        }
        if (pressure >= properties.hardCompressionThreshold()) {
            return PressureMode.HARD_COMPRESSION;
        }
        if (pressure >= properties.softCompressionThreshold()) {
            return PressureMode.SOFT_COMPRESSION;
        }
        return PressureMode.NORMAL;
    }

    private Map<ContentClass, Integer> allocateByMode(
            PressureMode mode, int availableForClasses) {
        Map<ContentClass, Integer> alloc =
                new EnumMap<>(ContentClass.class);

        switch (mode) {
            case NORMAL -> allocateNormal(alloc);
            case SOFT_COMPRESSION ->
                    allocateSoftCompression(alloc);
            case HARD_COMPRESSION ->
                    allocateHardCompression(alloc);
            case EMERGENCY ->
                    allocateEmergency(alloc, availableForClasses);
        }

        return alloc;
    }

    private void allocateNormal(Map<ContentClass, Integer> alloc) {
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                alloc.put(cc, cc.defaultBudgetTokens());
            }
        }
    }

    private void allocateSoftCompression(
            Map<ContentClass, Integer> alloc) {
        for (ContentClass cc : ContentClass.values()) {
            if (!cc.droppable()) {
                continue;
            }
            if (RETRIEVAL_CLASSES.contains(cc)) {
                int reduced = (int) Math.floor(
                        cc.defaultBudgetTokens()
                                * SOFT_REDUCTION_FACTOR);
                alloc.put(cc, reduced);
            } else {
                alloc.put(cc, cc.defaultBudgetTokens());
            }
        }
    }

    private void allocateHardCompression(
            Map<ContentClass, Integer> alloc) {
        for (ContentClass cc : ContentClass.values()) {
            if (!cc.droppable()) {
                continue;
            }
            int reduced = (int) Math.floor(
                    cc.defaultBudgetTokens()
                            * HARD_REDUCTION_FACTOR);
            alloc.put(cc, reduced);
        }
    }

    private void allocateEmergency(
            Map<ContentClass, Integer> alloc,
            int availableForClasses) {
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                alloc.put(cc, 0);
            }
        }
        int reserve = Math.min(
                EMERGENCY_RECENT_HISTORY_RESERVE,
                availableForClasses);
        alloc.put(ContentClass.RECENT_RAW_HISTORY,
                Math.max(0, reserve));
    }

    private int totalDroppableDemand() {
        int total = 0;
        for (ContentClass cc : ContentClass.values()) {
            if (cc.droppable()) {
                total += cc.defaultBudgetTokens();
            }
        }
        return total;
    }
}
