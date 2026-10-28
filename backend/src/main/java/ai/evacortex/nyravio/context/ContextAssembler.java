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

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ContextAssembler {

    private static final Logger log =
            LoggerFactory.getLogger(ContextAssembler.class);

    static final String HARD_COMPRESSION_NOTE =
            "Note: significant context reduction applied."
                    + " Be very concise and focused.";
    static final String EMERGENCY_NOTE =
            "IMPORTANT: Extreme context pressure."
                    + " Answer in 1-3 sentences only.";
    static final String UNKNOWN_MODEL = "unknown";
    static final int MIN_COMPRESSOR_RECENT_TURNS = 2;

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ContextEngineProperties properties;
    private final BudgetPlanner planner;
    private final TelemetryRingBuffer telemetryBuffer;
    private final List<ContentProvider> providers;
    private final ModelRepository modelRepository;

    public ContextAssembler(
            ContextEngineProperties properties,
            BudgetPlanner planner,
            TelemetryRingBuffer telemetryBuffer,
            List<ContentProvider> providers,
            ModelRepository modelRepository) {
        this.properties = properties;
        this.planner = planner;
        this.telemetryBuffer = telemetryBuffer;
        this.providers = providers != null
                ? List.copyOf(providers) : List.of();
        this.modelRepository = modelRepository;
    }

    public ChatCompletionRequest assemble(
            ChatCompletionRequest request, ProviderRoute route) {

        if (request.messages() == null
                || request.messages().isEmpty()) {
            return request;
        }

        long startNanos = System.nanoTime();

        AssemblyContext context = buildContext(request, route);

        Map<ContentClass, List<MessageEntry>> classified =
                classifyMessages(request.messages());

        int baseTokens = TokenEstimator.estimate(
                classified.getOrDefault(
                        ContentClass.BASE_INSTRUCTIONS, List.of()));
        int currentTokens = TokenEstimator.estimate(
                classified.getOrDefault(
                        ContentClass.CURRENT_INTERACTION, List.of()));
        int nonDroppableCost = baseTokens + currentTokens;

        int toolDescriptionTokens =
                TokenEstimator.estimateToolDefinitions(request.tools());

        BudgetPlan plan = planner.plan(
                nonDroppableCost, toolDescriptionTokens,
                context.contextWindow(),
                context.reservedOutputTokens());

        List<ContentBlock> blocks =
                buildBlocks(classified, plan, context);
        blocks = redistributeSurplus(blocks, classified, plan);

        List<MessageEntry> assembled = renderWindow(blocks);

        int totalPromptTokens =
                TokenEstimator.estimate(assembled) + toolDescriptionTokens;
        long durationMillis =
                (System.nanoTime() - startNanos) / NANOS_PER_MILLI;

        emitTelemetry(context, plan, blocks,
                totalPromptTokens, durationMillis);

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                List.copyOf(assembled),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                request.auxiliaryFields());
    }

    AssemblyContext buildContext(
            ChatCompletionRequest request, ProviderRoute route) {

        RequestMetadata metadata = request.metadata();
        String userId = metadata != null ? metadata.userId() : null;
        String projectId = metadata != null
                ? metadata.projectId() : null;
        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;

        int effectiveContextBudget = resolveContextBudget(
                route.tenantId(), request.modelIdentifier());

        String currentQuery = extractLastUserMessage(
                request.messages());

        return new AssemblyContext(
                route.tenantId(),
                userId,
                projectId,
                route.correlationId(),
                request.modelIdentifier(),
                effectiveContextBudget,
                properties.reservedOutputBudget(),
                chatId,
                currentQuery);
    }

    /**
     * Extracts the content of the last USER message from the request.
     * Used as the query for knowledge retrieval providers.
     */
    private String extractLastUserMessage(List<MessageEntry> messages) {
        if (messages == null) {
            return null;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER
                    && msg.content() != null
                    && !msg.content().isBlank()) {
                return msg.content();
            }
        }
        return null;
    }

    int resolveContextBudget(String tenantId,
                             String modelIdentifier) {
        int globalBudget = properties.totalContextBudget();

        if (modelRepository == null
                || tenantId == null
                || modelIdentifier == null) {
            return globalBudget;
        }

        try {
            return modelRepository
                    .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                            tenantId, modelIdentifier)
                    .map(RegisteredModel::getContextWindow)
                    .filter(cw -> cw != null && cw > 0)
                    .map(cw -> Math.min(cw, globalBudget))
                    .orElse(globalBudget);
        } catch (Exception e) {
            log.debug("Failed to resolve model context window"
                    + " for {}: {}", modelIdentifier, e.getMessage());
            return globalBudget;
        }
    }

    Map<ContentClass, List<MessageEntry>> classifyMessages(
            List<MessageEntry> messages) {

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
            result.put(ContentClass.CURRENT_INTERACTION,
                    List.copyOf(messages.subList(
                            currentStart, messages.size())));
        }

        classifyMiddleSection(messages, baseEnd, currentStart, result);

        return Collections.unmodifiableMap(result);
    }

    private int scanBaseInstructions(List<MessageEntry> messages) {
        int baseEnd = 0;
        for (int i = 0; i < messages.size(); i++) {
            LlmRole role = messages.get(i).role();
            if (role == LlmRole.SYSTEM
                    || role == LlmRole.DEVELOPER) {
                baseEnd = i + 1;
            } else {
                break;
            }
        }
        return baseEnd;
    }

    private int scanCurrentInteraction(
            List<MessageEntry> messages, int fromIndex) {

        for (int i = messages.size() - 1; i >= fromIndex; i--) {
            if (messages.get(i).role() == LlmRole.USER) {
                return i;
            }
        }
        return messages.size();
    }

    private void classifyMiddleSection(
            List<MessageEntry> messages,
            int baseEnd, int currentStart,
            Map<ContentClass, List<MessageEntry>> result) {

        List<MessageEntry> nonTool = new ArrayList<>();
        List<MessageEntry> referencedTurns = new ArrayList<>();

        for (int i = baseEnd; i < currentStart; i++) {
            MessageEntry msg = messages.get(i);
            if (isToolRelated(msg)) {
                referencedTurns.add(msg);
            } else {
                nonTool.add(msg);
            }
        }

        if (!nonTool.isEmpty()) {
            splitNonToolHistory(nonTool, result);
        }
        if (!referencedTurns.isEmpty()) {
            result.put(ContentClass.REFERENCED_TURNS,
                    List.copyOf(referencedTurns));
        }
    }

    private void splitNonToolHistory(
            List<MessageEntry> nonTool,
            Map<ContentClass, List<MessageEntry>> result) {

        List<List<MessageEntry>> turnGroups = groupIntoTurns(nonTool);
        int limit = properties.recentHistoryTurnLimit();

        if (turnGroups.size() <= limit) {
            result.put(ContentClass.RECENT_RAW_HISTORY,
                    List.copyOf(nonTool));
            return;
        }

        int splitIndex = turnGroups.size() - limit;

        List<MessageEntry> older = turnGroups.subList(0, splitIndex)
                .stream().flatMap(List::stream).toList();
        List<MessageEntry> recent = turnGroups.subList(splitIndex, turnGroups.size())
                .stream().flatMap(List::stream).toList();

        result.put(ContentClass.CONDENSED_HISTORY, List.copyOf(older));
        result.put(ContentClass.RECENT_RAW_HISTORY, List.copyOf(recent));
    }

    private boolean isToolRelated(MessageEntry msg) {
        if (msg.role() == LlmRole.TOOL) {
            return true;
        }
        return msg.role() == LlmRole.ASSISTANT
                && msg.toolCalls() != null
                && !msg.toolCalls().isBlank();
    }

    private List<ContentBlock> buildBlocks(
            Map<ContentClass, List<MessageEntry>> classified,
            BudgetPlan plan,
            AssemblyContext context) {

        List<ContentBlock> blocks = new ArrayList<>();

        for (ContentClass cc : ContentClass.sortedByRenderOrder()) {
            ContentProvider provider = findProvider(cc);
            if (provider != null) {
                int budget = plan.allocationFor(cc);
                try {
                    blocks.add(provider.provide(context, budget));
                } catch (Exception e) {
                    blocks.add(new ContentBlock(cc, List.of(), 0,
                            0, 0.0,
                            "error: " + e.getMessage(), false));
                }
                continue;
            }

            if (cc == ContentClass.RUNTIME_NOTES) {
                blocks.add(buildRuntimeNotesBlock(
                        plan.pressureMode()));
                continue;
            }

            if (cc == ContentClass.TOOL_DESCRIPTIONS) {
                int tokens = plan.allocationFor(cc);
                blocks.add(new ContentBlock(cc, List.of(), tokens,
                        0, 1.0, null, tokens > 0));
                continue;
            }

            List<MessageEntry> messages =
                    classified.getOrDefault(cc, List.of());

            if (messages.isEmpty()) {
                blocks.add(new ContentBlock(cc, List.of(), 0,
                        0, 0.0, null, false));
                continue;
            }

            if (!cc.droppable()) {
                int tokens = TokenEstimator.estimate(messages);
                blocks.add(new ContentBlock(cc, messages, tokens,
                        messages.size(), 1.0, null, true));
                continue;
            }

            blocks.add(buildDroppableBlock(cc, messages, plan));
        }

        return blocks;
    }

    private List<ContentBlock> redistributeSurplus(
            List<ContentBlock> blocks,
            Map<ContentClass, List<MessageEntry>> classified,
            BudgetPlan plan) {

        int surplus = 0;
        for (ContentBlock block : blocks) {
            ContentClass cc = block.contentClass();
            if (cc.droppable()
                    && cc != ContentClass.RECENT_RAW_HISTORY) {
                int allocated = plan.allocationFor(cc);
                if (block.tokenCount() < allocated) {
                    surplus += allocated - block.tokenCount();
                }
            }
        }

        if (surplus <= 0) {
            return blocks;
        }

        int historyIndex = -1;
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).contentClass()
                    == ContentClass.RECENT_RAW_HISTORY) {
                historyIndex = i;
                break;
            }
        }

        if (historyIndex < 0) {
            return blocks;
        }

        ContentBlock historyBlock = blocks.get(historyIndex);
        List<MessageEntry> historyMessages =
                classified.getOrDefault(
                        ContentClass.RECENT_RAW_HISTORY, List.of());

        if (historyMessages.isEmpty()
                || historyBlock.degradationReason() == null) {
            return blocks;
        }

        int expandedBudget = plan.allocationFor(
                ContentClass.RECENT_RAW_HISTORY) + surplus;
        List<MessageEntry> retrimmed = trimToBudget(
                ContentClass.RECENT_RAW_HISTORY,
                historyMessages, expandedBudget);
        int tokens = TokenEstimator.estimate(retrimmed);
        boolean degraded =
                retrimmed.size() < historyMessages.size();
        String reason = degraded
                ? "trimmed: " + retrimmed.size() + "/"
                        + historyMessages.size() + " items"
                : null;

        List<ContentBlock> result = new ArrayList<>(blocks);
        result.set(historyIndex, new ContentBlock(
                ContentClass.RECENT_RAW_HISTORY, retrimmed,
                tokens, retrimmed.size(), 1.0, reason,
                !retrimmed.isEmpty()));
        return result;
    }

    private ContentBlock buildDroppableBlock(
            ContentClass cc, List<MessageEntry> messages,
            BudgetPlan plan) {

        int budget = plan.allocationFor(cc);
        if (budget <= 0) {
            String reason =
                    plan.pressureMode() == PressureMode.EMERGENCY
                            ? "dropped: emergency pressure"
                            : "dropped: zero budget";
            return new ContentBlock(cc, List.of(), 0,
                    0, 0.0, reason, false);
        }

        List<MessageEntry> trimmed =
                trimToBudget(cc, messages, budget);
        int tokens = TokenEstimator.estimate(trimmed);
        boolean degraded = trimmed.size() < messages.size();
        String reason = degraded
                ? "trimmed: " + trimmed.size()
                        + "/" + messages.size() + " items"
                : null;
        return new ContentBlock(cc, trimmed, tokens,
                trimmed.size(), 1.0, reason, !trimmed.isEmpty());
    }

    private ContentBlock buildRuntimeNotesBlock(PressureMode mode) {
        String note = compressionNote(mode);
        if (note != null) {
            MessageEntry noteMessage = new MessageEntry(
                    LlmRole.DEVELOPER, note, null, null);
            List<MessageEntry> messages = List.of(noteMessage);
            int tokens = TokenEstimator.estimate(messages);
            return new ContentBlock(ContentClass.RUNTIME_NOTES,
                    messages, tokens, 1, 1.0, null, true);
        }
        return new ContentBlock(ContentClass.RUNTIME_NOTES,
                List.of(), 0, 0, 0.0, null, false);
    }

    private List<MessageEntry> trimToBudget(
            ContentClass cc, List<MessageEntry> messages,
            int budget) {

        if (cc == ContentClass.CONDENSED_HISTORY) {
            return ConversationHistoryCompressor.select(
                    messages, budget, MIN_COMPRESSOR_RECENT_TURNS);
        }
        if (cc == ContentClass.RECENT_RAW_HISTORY) {
            return trimRecentHistory(messages, budget);
        }
        if (cc == ContentClass.REFERENCED_TURNS) {
            return trimReferencedTurns(messages, budget);
        }
        return trimOldestFirst(messages, budget);
    }

    private List<MessageEntry> trimRecentHistory(
            List<MessageEntry> messages, int budget) {

        List<List<MessageEntry>> turns = groupIntoTurns(messages);
        int limit = properties.recentHistoryTurnLimit();
        if (turns.size() > limit) {
            turns = new ArrayList<>(
                    turns.subList(turns.size() - limit, turns.size()));
        } else {
            turns = new ArrayList<>(turns);
        }

        int totalTokens = 0;
        for (List<MessageEntry> turn : turns) {
            totalTokens += TokenEstimator.estimate(turn);
        }

        while (!turns.isEmpty() && totalTokens > budget) {
            totalTokens -= TokenEstimator.estimate(
                    turns.removeFirst());
        }

        if (turns.isEmpty()) {
            return List.of();
        }
        return turns.stream().flatMap(List::stream).toList();
    }

    private List<MessageEntry> trimReferencedTurns(
            List<MessageEntry> messages, int budget) {

        List<List<MessageEntry>> chains =
                groupIntoToolChains(messages);
        int limit = properties.referencedTurnsLimit();
        if (chains.size() > limit) {
            chains = new ArrayList<>(
                    chains.subList(
                            chains.size() - limit, chains.size()));
        } else {
            chains = new ArrayList<>(chains);
        }

        int totalTokens = 0;
        for (List<MessageEntry> chain : chains) {
            totalTokens += TokenEstimator.estimate(chain);
        }

        while (!chains.isEmpty() && totalTokens > budget) {
            totalTokens -= TokenEstimator.estimate(
                    chains.removeFirst());
        }

        if (chains.isEmpty()) {
            return List.of();
        }
        return chains.stream().flatMap(List::stream).toList();
    }

    private List<MessageEntry> trimOldestFirst(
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

    List<List<MessageEntry>> groupIntoTurns(
            List<MessageEntry> messages) {

        List<List<MessageEntry>> turns = new ArrayList<>();
        List<MessageEntry> current = new ArrayList<>();

        for (MessageEntry msg : messages) {
            if (msg.role() == LlmRole.USER && !current.isEmpty()) {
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

    List<List<MessageEntry>> groupIntoToolChains(
            List<MessageEntry> messages) {

        List<List<MessageEntry>> chains = new ArrayList<>();
        List<MessageEntry> current = new ArrayList<>();

        for (MessageEntry msg : messages) {
            if (msg.role() == LlmRole.ASSISTANT
                    && !current.isEmpty()) {
                chains.add(List.copyOf(current));
                current = new ArrayList<>();
            }
            current.add(msg);
        }
        if (!current.isEmpty()) {
            chains.add(List.copyOf(current));
        }
        return chains;
    }

    private List<MessageEntry> renderWindow(
            List<ContentBlock> blocks) {

        List<MessageEntry> window = new ArrayList<>();
        for (ContentBlock block : blocks) {
            if (block.included() && !block.messages().isEmpty()) {
                window.addAll(block.messages());
            }
        }
        return window;
    }

    String compressionNote(PressureMode mode) {
        return switch (mode) {
            case SOFT_COMPRESSION -> null;
            case HARD_COMPRESSION -> HARD_COMPRESSION_NOTE;
            case EMERGENCY -> EMERGENCY_NOTE;
            case NORMAL -> null;
        };
    }

    private ContentProvider findProvider(ContentClass cc) {
        for (ContentProvider provider : providers) {
            if (provider.targetClass() == cc) {
                return provider;
            }
        }
        return null;
    }

    String normalizeModelId(String modelIdentifier) {
        if (modelIdentifier == null || modelIdentifier.isBlank()) {
            return UNKNOWN_MODEL;
        }
        return modelIdentifier.strip().toLowerCase(Locale.ROOT);
    }

    private void emitTelemetry(
            AssemblyContext context, BudgetPlan plan,
            List<ContentBlock> blocks, int totalPromptTokens,
            long durationMillis) {

        int effectiveBudget = plan.totalAvailableTokens();
        double utilization = effectiveBudget > 0
                ? (double) totalPromptTokens / effectiveBudget
                : 0.0;

        List<ClassDecision> decisions = blocks.stream()
                .map(block -> new ClassDecision(
                        block.contentClass(),
                        plan.allocationFor(block.contentClass()),
                        block.tokenCount(),
                        block.itemCount(),
                        block.included(),
                        block.degradationReason() != null,
                        block.degradationReason(),
                        block.confidence()))
                .toList();

        var record = new AssemblyTelemetryRecord(
                context.correlationId(),
                context.chatId(),
                normalizeModelId(context.modelIdentifier()),
                totalPromptTokens,
                context.reservedOutputTokens(),
                effectiveBudget,
                utilization,
                plan.pressureMode(),
                durationMillis,
                System.currentTimeMillis(),
                decisions);

        telemetryBuffer.add(record);
    }
}
