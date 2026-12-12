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

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.ArrayList;
import java.util.List;

public final class ConversationHistoryCompressor {

    static final double TOOL_BOOST = 1.0;
    static final double MAX_LENGTH_BOOST = 0.5;
    static final double LENGTH_LOG_SCALE = 15.0;
    static final double SUBSTANTIVE_ASSISTANT_BOOST = 0.3;
    static final int SUBSTANTIVE_THRESHOLD = 200;
    static final String TRUNCATION_MARKER = " [truncated]";

    private ConversationHistoryCompressor() {}

    public static List<MessageEntry> select(
            List<MessageEntry> messages, int budgetTokens,
            int minRecentTurns) {

        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        if (budgetTokens <= 0) {
            return List.of();
        }

        // Group into turns BEFORE splitting so a turn is never
        // bisected across the older/recent boundary.
        List<List<MessageEntry>> turnGroups = groupTurns(messages);
        int clampedRecent = Math.max(0,
                Math.min(minRecentTurns, turnGroups.size()));
        int splitPoint = turnGroups.size() - clampedRecent;

        List<MessageEntry> recentBlock = turnGroups
                .subList(splitPoint, turnGroups.size()).stream()
                .flatMap(List::stream).toList();
        List<MessageEntry> olderBlock = turnGroups
                .subList(0, splitPoint).stream()
                .flatMap(List::stream).toList();

        List<MessageEntry> fittedRecent =
                fitRecentBlock(recentBlock, budgetTokens);
        int recentCost = estimateCost(fittedRecent);
        int remainingBudget = budgetTokens - recentCost;

        List<MessageEntry> selectedOlder =
                selectOlderTurns(olderBlock, remainingBudget);

        List<MessageEntry> result = new ArrayList<>(
                selectedOlder.size() + fittedRecent.size());
        result.addAll(selectedOlder);
        result.addAll(fittedRecent);
        return List.copyOf(result);
    }

    public static String trimMessage(String content, int maxTokens) {
        if (content == null) {
            return null;
        }
        int contentBudget = maxTokens - TokenEstimator.MESSAGE_OVERHEAD;
        if (contentBudget <= 0) {
            return TRUNCATION_MARKER;
        }
        int currentTokens = TokenEstimator.estimate(content);
        if (currentTokens <= contentBudget) {
            return content;
        }

        int markerTokens = TokenEstimator.estimate(TRUNCATION_MARKER);
        int availableTokens = contentBudget - markerTokens;
        if (availableTokens <= 0) {
            return TRUNCATION_MARKER;
        }

        int maxChars = (int) (availableTokens * TokenEstimator.CHARS_PER_TOKEN_DEFAULT
                / TokenEstimator.SAFETY_MARGIN);
        if (maxChars >= content.length()) {
            return content;
        }

        String candidate = content.substring(0, maxChars);
        int sentenceEnd = findLastSentenceBoundary(candidate);

        if (sentenceEnd > 0) {
            return candidate.substring(0, sentenceEnd) + TRUNCATION_MARKER;
        }
        return candidate + TRUNCATION_MARKER;
    }

    static double score(MessageEntry turn, int indexInOlderBlock, int olderBlockSize) {
        double recency = olderBlockSize <= 1
                ? 1.0
                : (double) indexInOlderBlock / (olderBlockSize - 1);

        double toolBoost = isToolRelated(turn) ? TOOL_BOOST : 0.0;

        int length = contentLength(turn);
        double lengthBoost = Math.min(MAX_LENGTH_BOOST, Math.log1p(length) / LENGTH_LOG_SCALE);

        double assistantBoost = turn.role() == LlmRole.ASSISTANT && length > SUBSTANTIVE_THRESHOLD
                ? SUBSTANTIVE_ASSISTANT_BOOST
                : 0.0;

        return recency + toolBoost + lengthBoost + assistantBoost;
    }

    /**
     * Selects whole conversational turns from the older block by
     * aggregated score. A turn starts with a USER message and
     * includes subsequent non-USER messages (ASSISTANT, TOOL, etc.)
     * up to the next USER. This preserves question-answer coherence
     * and prevents orphan assistant responses.
     */
    private static List<MessageEntry> selectOlderTurns(
            List<MessageEntry> olderBlock, int budget) {

        if (olderBlock.isEmpty() || budget <= 0) {
            return List.of();
        }

        List<List<MessageEntry>> turns = groupTurns(olderBlock);
        int turnCount = turns.size();

        record ScoredTurn(int index, double score, int tokenCost,
                          List<MessageEntry> messages) {}

        List<ScoredTurn> scored = new ArrayList<>(turnCount);
        for (int i = 0; i < turnCount; i++) {
            List<MessageEntry> turn = turns.get(i);
            double turnScore = scoreTurn(turn, i, turnCount);
            int cost = estimateCost(turn);
            scored.add(new ScoredTurn(i, turnScore, cost, turn));
        }

        scored.sort((a, b) -> {
            int cmp = Double.compare(b.score(), a.score());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.index(), b.index());
        });

        List<Integer> selectedIndices = new ArrayList<>();
        int used = 0;
        for (ScoredTurn entry : scored) {
            if (used + entry.tokenCost() > budget) {
                continue;
            }
            selectedIndices.add(entry.index());
            used += entry.tokenCost();
        }

        selectedIndices.sort(Integer::compareTo);

        List<MessageEntry> result = new ArrayList<>();
        for (int idx : selectedIndices) {
            result.addAll(turns.get(idx));
        }
        return result;
    }

    /**
     * Fits the recent block within budget by dropping whole turns
     * from the oldest end. Never splits a user-answer pair.
     */
    private static List<MessageEntry> fitRecentBlock(
            List<MessageEntry> recentBlock, int budget) {

        if (recentBlock.isEmpty()) {
            return List.of();
        }

        int totalCost = estimateCost(recentBlock);
        if (totalCost <= budget) {
            return List.copyOf(recentBlock);
        }

        List<List<MessageEntry>> turns = groupTurns(recentBlock);
        while (!turns.isEmpty() && totalCost > budget) {
            totalCost -= estimateCost(turns.removeFirst());
        }
        if (turns.isEmpty()) {
            return List.of();
        }
        return turns.stream().flatMap(List::stream).toList();
    }

    /**
     * Groups a flat message list into conversational turns. Each turn
     * starts with a USER message and includes subsequent non-USER
     * messages. Leading non-USER messages form a turn of their own.
     */
    static List<List<MessageEntry>> groupTurns(
            List<MessageEntry> messages) {
        List<List<MessageEntry>> turns = new ArrayList<>();
        List<MessageEntry> current = new ArrayList<>();
        for (MessageEntry msg : messages) {
            if (msg.role() == LlmRole.USER && !ContextAssembler.isServiceContent(msg) && !current.isEmpty()) {
                turns.add(List.copyOf(current));
                current = new ArrayList<>();
            }
            current.add(msg);
        }
        if (!current.isEmpty()) {
            turns.add(List.copyOf(current));
        }
        return turns;
    }

    /**
     * Aggregate score for a whole turn: max of member scores weighted
     * by recency position in the turn list.
     */
    static double scoreTurn(List<MessageEntry> turn,
                            int turnIndex, int turnCount) {
        double best = 0;
        for (MessageEntry msg : turn) {
            best = Math.max(best, score(msg, turnIndex, turnCount));
        }
        return best;
    }

    private static boolean isToolRelated(MessageEntry turn) {
        if (turn.role() == LlmRole.TOOL) {
            return true;
        }
        return turn.role() == LlmRole.ASSISTANT
                && turn.toolCalls() != null
                && !turn.toolCalls().isBlank();
    }

    private static int contentLength(MessageEntry turn) {
        return turn.content() == null ? 0 : turn.content().length();
    }

    private static int estimateCost(List<MessageEntry> messages) {
        int total = 0;
        for (MessageEntry msg : messages) {
            total += TokenEstimator.estimateMessage(msg);
        }
        return total;
    }

    private static int findLastSentenceBoundary(String text) {
        int lastPeriod = text.lastIndexOf('.');
        int lastNewline = text.lastIndexOf('\n');
        int boundary = Math.max(lastPeriod, lastNewline);
        return boundary > 0 ? boundary + 1 : -1;
    }
}
