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

import ai.evacortex.nyravio.corpus.RetrievedKnowledgeProvider;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ToolCallIntegrity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Partitions source messages for retention, then restores selected turns in source order. */
final class ConversationHistory {
    private ConversationHistory() {}

    /** Prefix for all service-injected message names. */
    private static final String SERVICE_NAME_PREFIX = "nyravio.";

    /**
     * Service content names for messages that are freshly re-injected
     * on each request (by ContentProviders or pipeline stages) and must
     * not accumulate as duplicates in conversation history.
     */
    private static final Set<String> REINJECTED_SERVICE_NAMES = Set.of(
            RetrievedKnowledgeProvider.RETRIEVAL_BLOCK_NAME,
            RetrievedKnowledgeProvider.RETRIEVAL_GUIDANCE_BLOCK_NAME,
            DurableUserFactsProvider.MEMORY_BLOCK_NAME,
            "nyravio.custom_instructions",
            "nyravio.style_preferences", SystemPromptProvider.PROJECT_INSTRUCTIONS,
            SystemPromptProvider.THREAD_INSTRUCTIONS);

    /**
     * Subset of re-injected content that carries user-defined instructions.
     * Unlike provider-backed content (retrieval, memory), instruction
     * service messages have no dedicated ContentProvider to re-supply them
     * during block building and must be preserved in BASE_INSTRUCTIONS.
     */
    private static final Set<String> INSTRUCTION_SERVICE_NAMES = Set.of(
            "nyravio.custom_instructions",
            "nyravio.style_preferences", SystemPromptProvider.PROJECT_INSTRUCTIONS,
            SystemPromptProvider.THREAD_INSTRUCTIONS);

    /**
     * Returns true when the message was injected by a server-side
     * service (memory, retrieval, etc.) rather than originating from
     * the end user. Classification relies on this to avoid treating
     * such messages as normal user queries or conversation history.
     */
    static boolean isServiceContent(MessageEntry msg) {
        return msg.name() != null
                && msg.name().startsWith(SERVICE_NAME_PREFIX);
    }

    /**
     * Returns true when the message is re-injected on each request
     * and should not appear in conversation history bins. Per-turn
     * service content (web search, attachments) is classified into
     * history normally.
     */
    private static boolean isReinjectedServiceContent(MessageEntry msg) {
        return msg.name() != null
                && REINJECTED_SERVICE_NAMES.contains(msg.name());
    }

    /**
     * Returns true when the message is re-injected instruction content
     * that must be preserved in BASE_INSTRUCTIONS rather than dropped.
     */
    private static boolean isInstructionServiceContent(MessageEntry msg) {
        return msg.name() != null
                && INSTRUCTION_SERVICE_NAMES.contains(msg.name());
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
            if (msg.role() == LlmRole.USER && !isServiceContent(msg) && !current.isEmpty()) {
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

    static Map<ContentClass, List<MessageEntry>> classify(
            List<MessageEntry> messages, int recentLimit) {

        if (messages == null || messages.isEmpty()) {
            return Map.of();
        }

        var result = new EnumMap<ContentClass, List<MessageEntry>>(
                ContentClass.class);

        int baseEnd = scanBaseInstructions(messages);
        if (baseEnd > 0) {
            result.put(ContentClass.BASE_INSTRUCTIONS,
                    List.copyOf(messages.subList(0, baseEnd)));
        }

        int currentStart = scanCurrentInteraction(messages, baseEnd);
        if (currentStart < messages.size()) {
            List<MessageEntry> current = messages
                    .subList(currentStart, messages.size())
                    .stream()
                    .filter(m -> !isReinjectedServiceContent(m))
                    .toList();
            if (!current.isEmpty()) {
                result.put(ContentClass.CURRENT_INTERACTION,
                        List.copyOf(current));
            }
        }

        classifyMiddleSection(messages, baseEnd, currentStart, result, recentLimit);

        return Collections.unmodifiableMap(result);
    }

    static int scanBaseInstructions(List<MessageEntry> messages) {
        int baseEnd = 0;
        for (int i = 0; i < messages.size(); i++) {
            LlmRole role = messages.get(i).role();
            if (role == LlmRole.SYSTEM
                    || role == LlmRole.DEVELOPER || isInstructionServiceContent(messages.get(i))) {
                baseEnd = i + 1;
            } else {
                break;
            }
        }
        return baseEnd;
    }

    static int scanCurrentInteraction(
            List<MessageEntry> messages, int fromIndex) {

        for (int i = messages.size() - 1; i >= fromIndex; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER
                    && !isServiceContent(msg)) {
                // Attached source messages immediately preceding the latest
                // question belong to the same non-droppable interaction.
                // Re-injected service content is excluded; per-request
                // attachments are included.
                int start = i;
                while (start > fromIndex
                        && messages.get(start - 1).role() == LlmRole.USER
                        && isServiceContent(messages.get(start - 1))
                        && !isReinjectedServiceContent(
                                messages.get(start - 1))) {
                    start--;
                }
                return start;
            }
        }
        return messages.size();
    }

    private static void classifyMiddleSection(
            List<MessageEntry> messages,
            int baseEnd, int currentStart,
            Map<ContentClass, List<MessageEntry>> result, int recentLimit) {

        List<MessageEntry> instructionService = new ArrayList<>();

        // Filter out re-injected service content, preserving instruction
        // content that has no dedicated provider.
        List<MessageEntry> filtered = new ArrayList<>();
        for (int i = baseEnd; i < currentStart; i++) {
            MessageEntry msg = messages.get(i);
            if (isReinjectedServiceContent(msg)) {
                if (isInstructionServiceContent(msg)) {
                    instructionService.add(msg);
                }
                continue;
            }
            filtered.add(msg);
        }

        if (!instructionService.isEmpty()) {
            List<MessageEntry> existing = result.getOrDefault(
                    ContentClass.BASE_INSTRUCTIONS, List.of());
            List<MessageEntry> merged = new ArrayList<>(existing);
            merged.addAll(instructionService);
            result.put(ContentClass.BASE_INSTRUCTIONS,
                    List.copyOf(merged));
        }

        if (filtered.isEmpty()) {
            return;
        }

        // Group into turns and classify whole turns as a unit.
        // A turn containing any tool-related message is classified
        // into REFERENCED_TURNS to prevent orphaning related questions
        // from their tool chains.
        List<List<MessageEntry>> turns = groupTurns(filtered);
        List<MessageEntry> nonTool = new ArrayList<>();
        List<MessageEntry> referencedTurns = new ArrayList<>();

        for (List<MessageEntry> turn : turns) {
            boolean hasToolContent =
                    turn.stream().anyMatch(ConversationHistory::isToolRelated);
            if (hasToolContent) {
                referencedTurns.addAll(turn);
            } else {
                nonTool.addAll(turn);
            }
        }

        if (!nonTool.isEmpty()) {
            splitNonToolHistory(nonTool, result, recentLimit);
        }
        if (!referencedTurns.isEmpty()) {
            result.put(ContentClass.REFERENCED_TURNS,
                    List.copyOf(referencedTurns));
        }
    }

    private static void splitNonToolHistory(
            List<MessageEntry> nonTool,
            Map<ContentClass, List<MessageEntry>> result, int recentLimit) {

        List<List<MessageEntry>> turnGroups = groupTurns(nonTool);

        if (turnGroups.size() <= recentLimit) {
            result.put(ContentClass.RECENT_RAW_HISTORY,
                    List.copyOf(nonTool));
            return;
        }

        int splitIndex = turnGroups.size() - recentLimit;

        List<MessageEntry> older = turnGroups.subList(0, splitIndex)
                .stream().flatMap(List::stream).toList();
        List<MessageEntry> recent = turnGroups.subList(splitIndex, turnGroups.size())
                .stream().flatMap(List::stream).toList();

        result.put(ContentClass.CONDENSED_HISTORY, List.copyOf(older));
        result.put(ContentClass.RECENT_RAW_HISTORY, List.copyOf(recent));
    }

    static boolean isToolRelated(MessageEntry msg) {
        if (msg.role() == LlmRole.TOOL) {
            return true;
        }
        return msg.role() == LlmRole.ASSISTANT
                && msg.toolCalls() != null
                && !msg.toolCalls().isBlank();
    }

    /** Render source messages chronologically while keeping tool-call turns atomic.
     * The content classes determine retention, never conversation ordering. */
    static List<MessageEntry> renderWindow(
            List<ContentBlock> blocks, List<MessageEntry> original) {
        List<MessageEntry> window = new ArrayList<>();
        java.util.IdentityHashMap<MessageEntry, Boolean> selected =
                new java.util.IdentityHashMap<>();
        for (ContentBlock block : blocks) {
            if (!block.included() || block.messages().isEmpty()) {
                continue;
            }
            switch (block.contentClass()) {
                case CONDENSED_HISTORY, REFERENCED_TURNS,
                        RECENT_RAW_HISTORY, CURRENT_INTERACTION -> {
                    for (MessageEntry message : block.messages()) {
                        selected.put(message, Boolean.TRUE);
                    }
                }
                default -> window.addAll(block.messages());
            }
        }
        int firstConversationMessage = scanBaseInstructions(original);
        for (int i = firstConversationMessage; i < original.size();) {
            MessageEntry message = original.get(i);
            if (message.role() == LlmRole.ASSISTANT
                    && message.toolCalls() != null
                    && !message.toolCalls().isBlank()) {
                int end = i + 1;
                while (end < original.size()
                        && original.get(end).role() == LlmRole.TOOL) {
                    end++;
                }
                boolean complete = end > i + 1;
                for (int j = i; j < end; j++) {
                    if (!selected.containsKey(original.get(j))) {
                        complete = false;
                        break;
                    }
                }
                if (complete && ToolCallIntegrity.complete(
                        message, original.subList(i + 1, end))) {
                    window.addAll(original.subList(i, end));
                }
                i = end;
            } else {
                // Orphan TOOL messages cannot be sent to a model provider.
                if (message.role() != LlmRole.TOOL && selected.containsKey(message)) {
                    window.add(message);
                }
                i++;
            }
        }
        return window;
    }
}
