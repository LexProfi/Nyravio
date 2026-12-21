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

import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.List;

/** Selects a suffix of whole turns for history and individual messages for other blocks. */
final class ContextBlockTrimmer {
    private static final int MIN_COMPRESSOR_RECENT_TURNS = 2;

    private ContextBlockTrimmer() {}

    static List<MessageEntry> trim(ContentClass cc, List<MessageEntry> messages,
                                   int budget, ContextEngineProperties properties) {
        return switch (cc) {
            case CONDENSED_HISTORY -> ConversationHistoryCompressor.select(
                    messages, budget, MIN_COMPRESSOR_RECENT_TURNS);
            case RECENT_RAW_HISTORY -> retainTurns(messages, budget, properties.recentHistoryTurnLimit());
            case REFERENCED_TURNS -> retainTurns(messages, budget, properties.referencedTurnsLimit());
            default -> trimOldestFirst(messages, budget);
        };
    }

    private static List<MessageEntry> retainTurns(List<MessageEntry> messages, int budget, int limit) {
        List<List<MessageEntry>> turns = ConversationHistory.groupTurns(messages);
        int start = turns.size();
        int earliest = Math.max(0, start - limit);
        // Only a contiguous suffix is eligible. Stop at the first turn that cannot fit.
        while (start > earliest) {
            int cost = TokenEstimator.estimate(turns.get(start - 1));
            if (cost > budget) {
                break;
            }
            budget -= cost;
            start--;
        }
        return turns.subList(start, turns.size()).stream().flatMap(List::stream).toList();
    }

    private static List<MessageEntry> trimOldestFirst(
            List<MessageEntry> messages, int budget) {

        int totalTokens = TokenEstimator.estimate(messages);
        int start = 0;
        while (start < messages.size() && totalTokens > budget) {
            totalTokens -= TokenEstimator.estimateMessage(
                    messages.get(start));
            start++;
        }
        if (start >= messages.size()) {
            return List.of();
        }
        return List.copyOf(messages.subList(start, messages.size()));
    }
}
