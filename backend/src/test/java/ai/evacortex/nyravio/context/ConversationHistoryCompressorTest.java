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
import static org.assertj.core.api.Assertions.within;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ConversationHistoryCompressorTest {

    private static MessageEntry user(String content) {
        return new MessageEntry(LlmRole.USER, content, null, null);
    }

    private static MessageEntry assistant(String content) {
        return new MessageEntry(LlmRole.ASSISTANT, content, null, null);
    }

    private static MessageEntry tool(String content, String callId) {
        return new MessageEntry(LlmRole.TOOL, content, callId, null);
    }

    private static MessageEntry assistantWithToolCalls(String toolCalls) {
        return new MessageEntry(LlmRole.ASSISTANT, null, null, toolCalls);
    }

    private static int cost(MessageEntry msg) {
        return TokenEstimator.estimateMessage(msg);
    }

    private static int totalCost(List<MessageEntry> msgs) {
        int total = 0;
        for (MessageEntry m : msgs) {
            total += cost(m);
        }
        return total;
    }

    @Nested
    class SelectEdgeCases {

        @Test
        void nullTurnsReturnsEmpty() {
            assertThat(ConversationHistoryCompressor.select(null, 1000, 2))
                    .isEmpty();
        }

        @Test
        void emptyTurnsReturnsEmpty() {
            assertThat(ConversationHistoryCompressor.select(List.of(), 1000, 2))
                    .isEmpty();
        }

        @Test
        void zeroBudgetReturnsEmpty() {
            var turns = List.of(user("hello"));
            assertThat(ConversationHistoryCompressor.select(turns, 0, 0))
                    .isEmpty();
        }

        @Test
        void negativeBudgetReturnsEmpty() {
            var turns = List.of(user("hello"));
            assertThat(ConversationHistoryCompressor.select(turns, -1, 0))
                    .isEmpty();
        }

        @Test
        void singleTurnFitsReturnedAlone() {
            var turn = user("hello");
            var result = ConversationHistoryCompressor.select(
                    List.of(turn), 1000, 1);
            assertThat(result).containsExactly(turn);
        }

        @Test
        void singleTurnExceedsBudgetReturnsEmpty() {
            var turn = user("x".repeat(1000));
            int turnCost = cost(turn);
            var result = ConversationHistoryCompressor.select(
                    List.of(turn), turnCost - 1, 1);
            assertThat(result).isEmpty();
        }

        @Test
        void nullContentTreatedAsZeroLength() {
            var turn = new MessageEntry(LlmRole.USER, null, null, null);
            var result = ConversationHistoryCompressor.select(
                    List.of(turn), 1000, 1);
            assertThat(result).hasSize(1);
        }
    }

    @Nested
    class SelectAllFit {

        @Test
        void allTurnsFitReturnedInOrder() {
            var turns = List.of(
                    user("Q1"), assistant("A1"),
                    user("Q2"), assistant("A2"));
            int budget = totalCost(turns) + 100;

            var result = ConversationHistoryCompressor.select(turns, budget, 2);

            assertThat(result).containsExactlyElementsOf(turns);
        }
    }

    @Nested
    class RecentBlock {

        @Test
        void recentBlockProtectedUnconditionally() {
            var old1 = user("old question");
            var old2 = assistant("old answer");
            var recent1 = user("recent question");
            var recent2 = assistant("recent answer");
            var turns = List.of(old1, old2, recent1, recent2);

            int recentCost = cost(recent1) + cost(recent2);
            var result = ConversationHistoryCompressor.select(
                    turns, recentCost, 2);

            assertThat(result).contains(recent1, recent2);
            assertThat(result).doesNotContain(old1, old2);
        }

        @Test
        void recentBlockExceedsBudgetTruncatedFromOldestTurn() {
            // Turn-level trimming: the first turn [r1, r2] is dropped
            // as a whole unit, preserving the second turn [r3, r4]
            var r1 = user("first recent");
            var r2 = assistant("first reply");
            var r3 = user("second recent");
            var r4 = assistant("second reply");
            var turns = List.of(r1, r2, r3, r4);

            int budgetForSecondTurn = cost(r3) + cost(r4);
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForSecondTurn, 4);

            assertThat(result).doesNotContain(r1, r2);
            assertThat(result).contains(r3, r4);
        }

        @Test
        void minRecentExceedsInputAllTreatedAsRecent() {
            var turns = List.of(user("Q1"), assistant("A1"));
            int budget = totalCost(turns) + 100;

            var result = ConversationHistoryCompressor.select(turns, budget, 10);

            assertThat(result).containsExactlyElementsOf(turns);
        }

        @Test
        void minRecentZeroAllScored() {
            var turns = List.of(
                    user("old"), assistant("old reply"),
                    user("new"), assistant("new reply"));
            int budget = totalCost(turns) + 100;

            var result = ConversationHistoryCompressor.select(turns, budget, 0);

            assertThat(result).containsExactlyElementsOf(turns);
        }

        @Test
        void finalTurnAlwaysPresentWhenBudgetAllows() {
            var t1 = user("first");
            var t2 = assistant("second");
            var t3 = user("third");
            var t4 = assistant("fourth");
            var last = user("the final question");
            var turns = List.of(t1, t2, t3, t4, last);

            int tightBudget = cost(last) + cost(t4);
            var result = ConversationHistoryCompressor.select(turns, tightBudget, 1);

            assertThat(result).isNotEmpty();
            assertThat(result.getLast()).isEqualTo(last);
        }

        @Test
        void budgetExactlyEqualsRecentBlockNoOlder() {
            var old1 = user("old question with some content");
            var recent = user("recent");
            var turns = List.of(old1, recent);

            int exactBudget = cost(recent);
            var result = ConversationHistoryCompressor.select(
                    turns, exactBudget, 1);

            assertThat(result).containsExactly(recent);
        }
    }

    @Nested
    class ScoredSelection {

        @Test
        void olderBlockScoredByRecency() {
            var oldest = user("oldest turn");
            var middle = user("middle turn");
            var newest = user("newest turn");
            var recent = user("recent protected");
            var turns = List.of(oldest, middle, newest, recent);

            int budgetForRecentPlusOne = cost(recent) + cost(newest);
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForRecentPlusOne, 1);

            assertThat(result).contains(newest, recent);
            assertThat(result).doesNotContain(oldest);
        }

        @Test
        void toolTurnsPrioritized() {
            // Turn containing a tool result gets TOOL_BOOST and
            // is selected over a plain turn
            var plain1 = user("plain question 1");
            var plain1a = assistant("plain answer 1");
            var toolQ = user("tool question");
            var toolResult = tool("tool result data", "call-1");
            var plain2 = user("plain question 2");
            var plain2a = assistant("plain answer 2");
            var recent = user("current");
            var turns = List.of(plain1, plain1a, toolQ, toolResult,
                    plain2, plain2a, recent);

            // Budget for recent + one older turn (tool turn)
            int toolTurnCost = cost(toolQ) + cost(toolResult);
            int budgetForRecentPlusTurn = cost(recent) + toolTurnCost;
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForRecentPlusTurn, 1);

            assertThat(result).contains(toolResult);
        }

        @Test
        void assistantWithToolCallsBoosted() {
            // Turn containing assistant+toolCalls gets TOOL_BOOST
            // and is selected over a plain turn
            var plain1 = user("plain message 1");
            var plain1a = assistant("plain answer 1");
            var toolQ = user("tool question");
            var withTools = assistantWithToolCalls("[{\"name\":\"search\"}]");
            var plain2 = user("plain message 2");
            var plain2a = assistant("plain answer 2");
            var recent = user("current");
            var turns = List.of(plain1, plain1a, toolQ, withTools,
                    plain2, plain2a, recent);

            int toolTurnCost = cost(toolQ) + cost(withTools);
            int budgetForRecentPlusTurn = cost(recent) + toolTurnCost;
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForRecentPlusTurn, 1);

            assertThat(result).contains(withTools);
        }

        @Test
        void toolCallIdMessageBoosted() {
            // Turn containing TOOL message gets TOOL_BOOST
            var plain1 = user("plain message 1");
            var plain1a = assistant("plain answer 1");
            var toolQ = user("tool question");
            var withCallId = new MessageEntry(
                    LlmRole.TOOL, "result", "call-99", null);
            var plain2 = user("plain message 2");
            var plain2a = assistant("plain answer 2");
            var recent = user("current");
            var turns = List.of(plain1, plain1a, toolQ, withCallId,
                    plain2, plain2a, recent);

            int toolTurnCost = cost(toolQ) + cost(withCallId);
            int budget = cost(recent) + toolTurnCost;
            var result = ConversationHistoryCompressor.select(
                    turns, budget, 1);

            assertThat(result).contains(withCallId);
        }

        @Test
        void substantiveAssistantBoosted() {
            // Turn containing a substantive assistant gets higher score
            var q1 = user("short question");
            var shortReply = assistant("ok");
            var q2 = user("deep question");
            var longReply = assistant("x".repeat(300));
            var q3 = user("trivial");
            var trivialReply = assistant("yes");
            var recent = user("current");
            var turns = List.of(q1, shortReply, q2, longReply,
                    q3, trivialReply, recent);

            // Budget for recent + one older turn
            int substantiveTurnCost = cost(q2) + cost(longReply);
            int budget = cost(recent) + substantiveTurnCost;
            var result = ConversationHistoryCompressor.select(
                    turns, budget, 1);

            assertThat(result).contains(longReply);
        }

        @Test
        void contentLengthBoostCapped() {
            var veryLong = user("x".repeat(100_000));
            double score = ConversationHistoryCompressor.score(veryLong, 0, 1);

            assertThat(score).isLessThanOrEqualTo(
                    1.0 + ConversationHistoryCompressor.MAX_LENGTH_BOOST + 0.01);
        }

        @Test
        void greedyFitRespectsExactBudget() {
            List<MessageEntry> turns = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                turns.add(user("Turn " + i));
            }
            turns.add(user("recent"));

            int totalAll = totalCost(turns);
            int halfBudget = totalAll / 2;
            var result = ConversationHistoryCompressor.select(turns, halfBudget, 1);

            assertThat(result).isNotEmpty();
            assertThat(totalCost(result)).isLessThanOrEqualTo(halfBudget);
        }

        @Test
        void allOlderTurnsExceedBudgetOnlyRecentReturned() {
            var expensive = user("x".repeat(5000));
            var recent = user("recent");
            var turns = List.of(expensive, recent);

            int budgetForRecent = cost(recent);
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForRecent, 1);

            assertThat(result).containsExactly(recent);
        }

        @Test
        void shortAssistantNoSubstantiveBoost() {
            String shortContent = "ok";
            var shortAssistant = assistant(shortContent);
            double score = ConversationHistoryCompressor.score(shortAssistant, 0, 1);

            double recency = 1.0;
            double lengthBoost = Math.min(
                    ConversationHistoryCompressor.MAX_LENGTH_BOOST,
                    Math.log1p(shortContent.length())
                            / ConversationHistoryCompressor.LENGTH_LOG_SCALE);
            assertThat(score).isCloseTo(recency + lengthBoost, within(0.01));
        }

        @Test
        void greedyFitSkipsOversizedAndContinues() {
            var small1 = user("a");
            var large = user("x".repeat(2000));
            var small2 = user("b");
            var recent = user("r");
            var turns = List.of(small1, large, small2, recent);

            int budget = cost(recent) + cost(small1) + cost(small2) + 1;
            var result = ConversationHistoryCompressor.select(turns, budget, 1);

            assertThat(result).doesNotContain(large);
            assertThat(result).contains(recent, small1, small2);
        }
    }

    @Nested
    class OutputOrdering {

        @Test
        void outputInChronologicalOrder() {
            var t1 = user("first");
            var t2 = assistant("second");
            var t3 = user("third");
            var t4 = assistant("fourth");
            var t5 = user("fifth");
            var turns = List.of(t1, t2, t3, t4, t5);

            var result = ConversationHistoryCompressor.select(turns, 10_000, 1);

            for (int i = 0; i < result.size() - 1; i++) {
                int idxA = turns.indexOf(result.get(i));
                int idxB = turns.indexOf(result.get(i + 1));
                assertThat(idxA).isLessThan(idxB);
            }
        }

        @Test
        void chronologicalOrderPreservedAfterScoredDrops() {
            var t1 = user("first");
            var t2 = user("second");
            var t3 = user("third");
            var t4 = user("fourth");
            var recent = user("recent");
            var turns = List.of(t1, t2, t3, t4, recent);

            int budgetForTwo = cost(recent) + cost(t3) + cost(t4);
            var result = ConversationHistoryCompressor.select(
                    turns, budgetForTwo, 1);

            assertThat(result).contains(t3, t4, recent);
            assertThat(result).doesNotContain(t1, t2);
            int t3Idx = result.indexOf(t3);
            int t4Idx = result.indexOf(t4);
            int recentIdx = result.indexOf(recent);
            assertThat(t3Idx).isLessThan(t4Idx);
            assertThat(t4Idx).isLessThan(recentIdx);
        }

        @Test
        void deterministic() {
            var turns = List.of(
                    user("Q1"), assistant("A1"),
                    user("Q2"), assistant("A2"),
                    tool("R", "c1"),
                    user("Q3"), assistant("A3"),
                    user("recent"));

            var result1 = ConversationHistoryCompressor.select(turns, 500, 2);
            var result2 = ConversationHistoryCompressor.select(turns, 500, 2);

            assertThat(result1).isEqualTo(result2);
        }
    }

    @Nested
    class ScoreFunction {

        @Test
        void scoreOldestInLargeBlockNearZero() {
            var turn = user("short");
            double score = ConversationHistoryCompressor.score(turn, 0, 10);
            assertThat(score).isCloseTo(0.0, within(0.15));
        }

        @Test
        void scoreNewestInOlderBlockHasRecencyOne() {
            var turn = user("short");
            double score = ConversationHistoryCompressor.score(turn, 9, 10);
            assertThat(score).isGreaterThan(1.0);
        }

        @Test
        void scoreToolTurnHasBoost() {
            var toolTurn = tool("result", "call-1");
            var plainTurn = user("question");
            double toolScore = ConversationHistoryCompressor.score(toolTurn, 0, 5);
            double plainScore = ConversationHistoryCompressor.score(plainTurn, 0, 5);
            assertThat(toolScore - plainScore)
                    .isCloseTo(ConversationHistoryCompressor.TOOL_BOOST, within(0.1));
        }

        @Test
        void scoreSingleTurnOlderBlockRecencyIsOne() {
            var turn = user("only turn");
            double score = ConversationHistoryCompressor.score(turn, 0, 1);
            assertThat(score).isGreaterThanOrEqualTo(1.0);
        }

        @Test
        void scoreUnknownRoleNoBoosts() {
            var turn = new MessageEntry(LlmRole.DEVELOPER, "dev note", null, null);
            double score = ConversationHistoryCompressor.score(turn, 0, 1);
            double expectedRecency = 1.0;
            double expectedLength = Math.min(
                    ConversationHistoryCompressor.MAX_LENGTH_BOOST,
                    Math.log1p(8) / ConversationHistoryCompressor.LENGTH_LOG_SCALE);
            assertThat(score).isCloseTo(expectedRecency + expectedLength, within(0.01));
        }

        @Test
        void scoreSubstantiveAssistantGetsBothBoosts() {
            String longContent = "x".repeat(300);
            var turn = assistant(longContent);
            double score = ConversationHistoryCompressor.score(turn, 0, 1);
            assertThat(score).isGreaterThanOrEqualTo(
                    1.0 + ConversationHistoryCompressor.SUBSTANTIVE_ASSISTANT_BOOST);
        }
    }

    @Nested
    class TrimMessage {

        @Test
        void nullReturnsNull() {
            assertThat(ConversationHistoryCompressor.trimMessage(null, 100))
                    .isNull();
        }

        @Test
        void alreadyFitsReturnsUnchanged() {
            String content = "Short message.";
            String result = ConversationHistoryCompressor.trimMessage(content, 1000);
            assertThat(result).isEqualTo(content);
        }

        @Test
        void truncatedAtSentenceBoundary() {
            String content = "First sentence. Second sentence. Third sentence that is very long.";
            int maxTokens = TokenEstimator.estimate("First sentence. Second sentence.")
                    + 2 + TokenEstimator.MESSAGE_OVERHEAD;
            String result = ConversationHistoryCompressor.trimMessage(content, maxTokens);

            assertThat(result).endsWith(ConversationHistoryCompressor.TRUNCATION_MARKER);
            assertThat(result).contains("First sentence.");
        }

        @Test
        void truncatedAtNewlineBoundary() {
            String content = "Line one\nLine two\nLine three that is much longer than the others";
            int maxTokens = TokenEstimator.estimate("Line one\nLine two\n")
                    + 2 + TokenEstimator.MESSAGE_OVERHEAD;
            String result = ConversationHistoryCompressor.trimMessage(content, maxTokens);

            assertThat(result).endsWith(ConversationHistoryCompressor.TRUNCATION_MARKER);
            assertThat(result).contains("Line one");
        }

        @Test
        void noSentenceBoundaryCutsAtCharLimit() {
            String content = "a".repeat(1000);
            int maxTokens = 50;
            String result = ConversationHistoryCompressor.trimMessage(content, maxTokens);

            assertThat(result).endsWith(ConversationHistoryCompressor.TRUNCATION_MARKER);
            assertThat(result.length()).isLessThan(content.length());
        }

        @Test
        void markerAlwaysAppended() {
            String content = "x".repeat(500);
            String result = ConversationHistoryCompressor.trimMessage(content, 20);

            assertThat(result).endsWith(ConversationHistoryCompressor.TRUNCATION_MARKER);
        }

        @Test
        void verySmallBudgetReturnsMarkerOnly() {
            String content = "x".repeat(500);
            String result = ConversationHistoryCompressor.trimMessage(content, 1);

            assertThat(result).isEqualTo(ConversationHistoryCompressor.TRUNCATION_MARKER);
        }

        @Test
        void trimmedContentFitsWithinMessageBudget() {
            String content = "x".repeat(500);
            int maxTokens = 30;
            String result = ConversationHistoryCompressor.trimMessage(content, maxTokens);

            var wrapped = new MessageEntry(LlmRole.USER, result, null, null);
            assertThat(TokenEstimator.estimateMessage(wrapped))
                    .isLessThanOrEqualTo(maxTokens);
        }

        @Test
        void overheadOnlyBudgetReturnsMarker() {
            String content = "x".repeat(100);
            int maxTokens = TokenEstimator.MESSAGE_OVERHEAD;
            String result = ConversationHistoryCompressor.trimMessage(content, maxTokens);

            assertThat(result).isEqualTo(ConversationHistoryCompressor.TRUNCATION_MARKER);
        }
    }

    @Nested
    class TurnLevelGranularity {

        @Test
        void selectPreservesCompleteTurns() {
            // 3 older turns + 1 recent
            var msgs = List.of(
                    user("Q1"), assistant("A1"),
                    user("Q2"), assistant("A2"),
                    user("Q3"), assistant("A3"),
                    user("recent"));

            int recentCost = cost(user("recent"));
            int oneTurnCost = cost(user("Q3"))
                    + cost(assistant("A3"));
            int budget = recentCost + oneTurnCost + 1;

            var result = ConversationHistoryCompressor.select(
                    msgs, budget, 1);

            // Every ASSISTANT in result must have a USER before it
            for (int i = 0; i < result.size(); i++) {
                if (result.get(i).role() == LlmRole.ASSISTANT) {
                    boolean hasPrecedingUser = false;
                    for (int j = i - 1; j >= 0; j--) {
                        if (result.get(j).role() == LlmRole.USER) {
                            hasPrecedingUser = true;
                            break;
                        }
                    }
                    assertThat(hasPrecedingUser)
                            .as("no orphan assistant at index %d", i)
                            .isTrue();
                }
            }
        }

        @Test
        void fitRecentBlockDropsWholeTurns() {
            // Recent block: 2 turns that exceed budget
            var r1 = user("first Q");
            var r2 = assistant("first A");
            var r3 = user("second Q");
            var r4 = assistant("second A");
            var msgs = List.of(r1, r2, r3, r4);

            // Budget fits only the second turn
            int secondTurnCost = cost(r3) + cost(r4);
            var result = ConversationHistoryCompressor.select(
                    msgs, secondTurnCost, 4);

            // First turn's assistant must not be orphaned
            if (result.contains(r2)) {
                assertThat(result).contains(r1);
            }
            // Result fits budget
            assertThat(totalCost(result))
                    .isLessThanOrEqualTo(secondTurnCost);
        }

        @Test
        void turnGroupingPreservesOrder() {
            var turns = ConversationHistoryCompressor.groupTurns(
                    List.of(
                            user("Q1"), assistant("A1"),
                            user("Q2"), assistant("A2")));

            assertThat(turns).hasSize(2);
            assertThat(turns.get(0)).containsExactly(
                    user("Q1"), assistant("A1"));
            assertThat(turns.get(1)).containsExactly(
                    user("Q2"), assistant("A2"));
        }

        @Test
        void turnGroupingHandlesLeadingAssistant() {
            var turns = ConversationHistoryCompressor.groupTurns(
                    List.of(
                            assistant("orphan"),
                            user("Q1"), assistant("A1")));

            assertThat(turns).hasSize(2);
            assertThat(turns.get(0)).containsExactly(
                    assistant("orphan"));
            assertThat(turns.get(1)).containsExactly(
                    user("Q1"), assistant("A1"));
        }

        @Test
        void turnScoreAggregatesMembers() {
            var turn = List.of(
                    user("question"),
                    assistant("x".repeat(300)));

            double turnScore =
                    ConversationHistoryCompressor.scoreTurn(
                            turn, 0, 1);
            double userScore =
                    ConversationHistoryCompressor.score(
                            user("question"), 0, 1);
            double assistantScore =
                    ConversationHistoryCompressor.score(
                            assistant("x".repeat(300)), 0, 1);

            // Turn score is the max of member scores
            assertThat(turnScore)
                    .isEqualTo(Math.max(userScore, assistantScore));
        }
    }

    // ── Regression: grouping before older/recent split ──

    @Nested
    class TurnBoundarySplit {

        @Test
        void selectGroupsBeforeSplitPreventingTurnBisection() {
            // 3 turns: [U1,A1], [U2,A2], [U3,A3]
            // minRecentTurns=1 → split at turn boundary, not message
            // boundary. The recent block must be a whole turn.
            var msgs = List.of(
                    user("Q1"), assistant("A1"),
                    user("Q2"), assistant("A2"),
                    user("Q3"), assistant("A3"));

            int allCost = totalCost(msgs);
            // Budget fits everything
            var result = ConversationHistoryCompressor.select(
                    msgs, allCost + 100, 1);

            // All messages preserved, no turn was bisected
            assertThat(result).containsExactlyElementsOf(msgs);

            // Verify structural integrity: every ASSISTANT has a
            // preceding USER in the same turn
            for (int i = 0; i < result.size(); i++) {
                if (result.get(i).role() == LlmRole.ASSISTANT) {
                    assertThat(i).isGreaterThan(0);
                    assertThat(result.get(i - 1).role())
                            .isEqualTo(LlmRole.USER);
                }
            }
        }

        @Test
        void selectNeverSplitsMultiMessageTurnAcrossBoundary() {
            // Turn with 3 messages: [U1, A1-part1, A1-part2]
            // followed by [U2, A2]. With minRecentTurns=1, the
            // split must not bisect the first turn.
            var msgs = List.of(
                    user("Q1"),
                    assistant("Part1"),
                    assistant("Part2"),
                    user("Q2"),
                    assistant("A2"));

            int allCost = totalCost(msgs);
            var result = ConversationHistoryCompressor.select(
                    msgs, allCost + 100, 1);

            // Recent block is the last turn [U2, A2]
            // Older block is [U1, Part1, Part2] — all present
            assertThat(result).containsExactlyElementsOf(msgs);
        }
    }
}
