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
import ai.evacortex.nyravio.llm.ToolCallIntegrity;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.corpus.RetrievedKnowledgeProvider;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    /** Prefix for all service-injected message names. */
    static final String SERVICE_NAME_PREFIX = "nyravio.";

    /**
     * Service content names for messages that are freshly re-injected
     * on each request (by ContentProviders or pipeline stages) and must
     * not accumulate as duplicates in conversation history.
     */
    static final Set<String> REINJECTED_SERVICE_NAMES = Set.of(
            RetrievedKnowledgeProvider.RETRIEVAL_BLOCK_NAME,
            RetrievedKnowledgeProvider.RETRIEVAL_GUIDANCE_BLOCK_NAME,
            DurableUserFactsProvider.MEMORY_BLOCK_NAME,
            "nyravio.custom_instructions",
            "nyravio.style_preferences");

    /**
     * Subset of re-injected content that carries user-defined instructions.
     * Unlike provider-backed content (retrieval, memory), instruction
     * service messages have no dedicated ContentProvider to re-supply them
     * during block building and must be preserved in BASE_INSTRUCTIONS.
     */
    static final Set<String> INSTRUCTION_SERVICE_NAMES = Set.of(
            "nyravio.custom_instructions",
            "nyravio.style_preferences");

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

        List<MessageEntry> fullBaseInstructions =
                buildFullBaseInstructions(classified, context);
        int baseTokens = TokenEstimator.estimate(fullBaseInstructions);
        int currentTokens = TokenEstimator.estimate(
                classified.getOrDefault(
                        ContentClass.CURRENT_INTERACTION, List.of()));
        int runtimeNotesCost = estimateMaxRuntimeNotesCost();
        int nonDroppableCost =
                baseTokens + currentTokens + runtimeNotesCost;

        int toolDescriptionTokens =
                TokenEstimator.estimateToolDefinitions(request.tools());

        Map<ContentClass, Integer> demandMap =
                buildDemandMap(classified, context);

        BudgetPlan plan = planner.plan(
                nonDroppableCost, toolDescriptionTokens,
                context.contextWindow(),
                context.reservedOutputTokens(),
                demandMap);

        List<ContentBlock> blocks = buildBlocks(
                classified, plan, context, fullBaseInstructions);
        blocks = redistributeSurplus(blocks, classified, plan);

        List<MessageEntry> assembled = renderWindow(blocks, request.messages());

        int totalPromptTokens =
                TokenEstimator.estimate(assembled) + toolDescriptionTokens;
        long durationMillis =
                (System.nanoTime() - startNanos) / NANOS_PER_MILLI;

        emitTelemetry(context, plan, blocks,
                totalPromptTokens, durationMillis);

        Map<String, String> aux = request.auxiliaryFields() != null
                ? new java.util.HashMap<>(request.auxiliaryFields())
                : new java.util.HashMap<>();

        for (ContentBlock block : blocks) {
            if (block.contentClass() == ContentClass.RETRIEVED_KNOWLEDGE && block.metadata() != null) {
                String rejected = block.metadata().get(DocumentEvidence.REJECTED_AUX_KEY);
                if (rejected != null) {
                    aux.put(DocumentEvidence.REJECTED_AUX_KEY, rejected);
                }
            }
        }

        for (ContentBlock block : blocks) {
            if (block.contentClass() == ContentClass.DURABLE_USER_FACTS
                    && block.included() && block.itemCount() > 0) {
                aux.put("nyravio.memory_facts_count",
                        String.valueOf(block.itemCount()));
                if (block.metadata() != null
                        && block.metadata().containsKey("fact_ids")) {
                    aux.put(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY,
                            block.metadata().get("fact_ids"));
                }
                break;
            }
        }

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
                Collections.unmodifiableMap(aux));
    }

    AssemblyContext buildContext(
            ChatCompletionRequest request, ProviderRoute route) {

        RequestMetadata metadata = request.metadata();
        String userId = metadata != null ? metadata.userId() : null;
        String projectId = metadata != null
                ? metadata.projectId() : null;
        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;
        String resolvedModelId = request.auxiliaryFields() != null
                ? request.auxiliaryFields()
                        .get("nyravio.resolved_model_id") : null;

        int effectiveContextBudget = resolveContextBudget(
                route.tenantId(), request.modelIdentifier(),
                resolvedModelId);

        int effectiveOutputReserve = effectiveOutputReserve(
                request, properties.reservedOutputBudget());

        String currentQuery = extractLastUserMessage(
                request.messages());

        return new AssemblyContext(
                route.tenantId(),
                userId,
                projectId,
                route.correlationId(),
                request.modelIdentifier(),
                effectiveContextBudget,
                effectiveOutputReserve,
                chatId,
                currentQuery,
                resolvedModelId,
                request.auxiliaryFields() == null ? null
                        : request.auxiliaryFields().get(
                                ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver.REQUEST_MODE));
    }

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
    static boolean isReinjectedServiceContent(MessageEntry msg) {
        return msg.name() != null
                && REINJECTED_SERVICE_NAMES.contains(msg.name());
    }

    /**
     * Returns true when the message is re-injected instruction content
     * that must be preserved in BASE_INSTRUCTIONS rather than dropped.
     */
    static boolean isInstructionServiceContent(MessageEntry msg) {
        return msg.name() != null
                && INSTRUCTION_SERVICE_NAMES.contains(msg.name());
    }

    /**
     * Extracts the content of the last genuine USER message from the
     * request. Service-injected USER messages are skipped.
     */
    private String extractLastUserMessage(List<MessageEntry> messages) {
        if (messages == null) {
            return null;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER
                    && !isServiceContent(msg)
                    && msg.content() != null
                    && !msg.content().isBlank()) {
                return msg.content();
            }
        }
        return null;
    }

    int resolveContextBudget(String tenantId, String modelIdentifier) {
        return resolveContextBudget(tenantId, modelIdentifier, null);
    }

    int resolveContextBudget(String tenantId,
                             String modelIdentifier, String selectedModelId) {
        int globalBudget = properties.totalContextBudget();
        if (selectedModelId != null && modelRepository != null && tenantId != null) {
            try {
                var selected = modelRepository.findByIdAndTenantId(selectedModelId, tenantId);
                if (selected.isPresent()) {
                    Integer window = selected.get().getContextWindow();
                    if (window != null && window > 0) {
                        return Math.min(window, globalBudget);
                    }
                }
            } catch (Exception e) {
                log.debug("Selected model context lookup failed: {}", e.getMessage());
            }
            // Authoritative resolved model ID was provided; do not fall
            // through to an arbitrary first-by-baseModelId match.
            return globalBudget;
        }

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
                        && !isReinjectedServiceContent(
                                messages.get(start - 1))) {
                    start--;
                }
                return start;
            }
        }
        return messages.size();
    }

    private void classifyMiddleSection(
            List<MessageEntry> messages,
            int baseEnd, int currentStart,
            Map<ContentClass, List<MessageEntry>> result) {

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
        List<List<MessageEntry>> turns = groupIntoTurns(filtered);
        List<MessageEntry> nonTool = new ArrayList<>();
        List<MessageEntry> referencedTurns = new ArrayList<>();

        for (List<MessageEntry> turn : turns) {
            boolean hasToolContent =
                    turn.stream().anyMatch(this::isToolRelated);
            if (hasToolContent) {
                referencedTurns.addAll(turn);
            } else {
                nonTool.addAll(turn);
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
            AssemblyContext context,
            List<MessageEntry> fullBaseInstructions) {

        List<ContentBlock> blocks = new ArrayList<>();

        for (ContentClass cc : ContentClass.sortedByRenderOrder()) {

            // BASE_INSTRUCTIONS already built before planning
            if (cc == ContentClass.BASE_INSTRUCTIONS) {
                if (fullBaseInstructions != null
                        && !fullBaseInstructions.isEmpty()) {
                    int tokens = TokenEstimator.estimate(
                            fullBaseInstructions);
                    blocks.add(new ContentBlock(cc,
                            fullBaseInstructions, tokens,
                            fullBaseInstructions.size(), 1.0,
                            null, true));
                } else {
                    blocks.add(new ContentBlock(cc, List.of(), 0,
                            0, 0.0, null, false));
                }
                continue;
            }

            ContentProvider provider = findProvider(cc);
            if (provider != null) {
                int budget = plan.allocationFor(cc);
                if (cc.droppable() && budget <= 0) {
                    blocks.add(new ContentBlock(cc, List.of(), 0,
                            0, 0.0, "skipped: zero budget", false));
                    continue;
                }
                try {
                    ContentBlock provided =
                            provider.provide(context, budget);
                    blocks.add(provided);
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

        // No redistribution under emergency pressure
        if (plan.pressureMode() == PressureMode.EMERGENCY) {
            return blocks;
        }

        // Surplus = budget allocated to non-degraded blocks but unused,
        // plus any unallocated remainder.
        int perClassSurplus = 0;
        int totalDroppableAllocated = 0;
        for (ContentBlock block : blocks) {
            ContentClass cc = block.contentClass();
            if (!cc.droppable()) {
                continue;
            }
            int allocated = plan.allocationFor(cc);
            totalDroppableAllocated += allocated;
            if (block.degradationReason() == null
                    && block.tokenCount() < allocated) {
                perClassSurplus += allocated - block.tokenCount();
            }
        }

        int availableForClasses = Math.max(0,
                plan.totalAvailableTokens() - plan.nonDroppableCost()
                        - plan.allocationFor(ContentClass.TOOL_DESCRIPTIONS));
        int unallocated = Math.max(0,
                availableForClasses - totalDroppableAllocated);
        int surplus = perClassSurplus + unallocated;

        if (surplus <= 0) {
            return blocks;
        }

        List<ContentBlock> result = new ArrayList<>(blocks);

        // Distribute surplus to degraded blocks in stability order
        // (most stable first) so evidence blocks and recent history
        // recover before less critical content.
        for (ContentClass cc : ContentClass.droppableSortedByStabilityDesc()) {
            if (surplus <= 0) {
                break;
            }
            int blockIndex = -1;
            for (int i = 0; i < result.size(); i++) {
                if (result.get(i).contentClass() == cc) {
                    blockIndex = i;
                    break;
                }
            }
            if (blockIndex < 0) {
                continue;
            }
            ContentBlock current = result.get(blockIndex);
            if (current.degradationReason() == null) {
                continue;
            }
            List<MessageEntry> fullMessages =
                    classified.getOrDefault(cc, List.of());
            if (fullMessages.isEmpty()) {
                continue;
            }
            int expandedBudget = plan.allocationFor(cc) + surplus;
            int hardCap = cc.hardCapTokens();
            if (hardCap > 0) {
                expandedBudget = Math.min(expandedBudget, hardCap);
            }
            List<MessageEntry> retrimmed =
                    trimToBudget(cc, fullMessages, expandedBudget);
            int tokens = TokenEstimator.estimate(retrimmed);
            int consumed = tokens - current.tokenCount();
            if (consumed > 0) {
                surplus -= consumed;
            }
            boolean degraded =
                    retrimmed.size() < fullMessages.size();
            String reason = degraded
                    ? "trimmed: " + retrimmed.size() + "/"
                            + fullMessages.size() + " items"
                    : null;
            result.set(blockIndex, new ContentBlock(cc, retrimmed,
                    tokens, retrimmed.size(), 1.0, reason,
                    !retrimmed.isEmpty()));
        }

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

        List<List<MessageEntry>> turns =
                groupIntoTurns(messages);
        int limit = properties.referencedTurnsLimit();
        if (turns.size() > limit) {
            turns = new ArrayList<>(
                    turns.subList(
                            turns.size() - limit, turns.size()));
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

    /** Unified output reserve that accounts for reasoning model budget
     *  stored in auxiliaryFields after ReasoningModelAdaptationStage
     *  nulls maxOutputTokens. */
    static int effectiveOutputReserve(ChatCompletionRequest request,
                                       int configuredReserve) {
        int requested = (request.maxOutputTokens() != null
                ? request.maxOutputTokens() : 0)
                + (request.thinkingBudget() != null
                        ? request.thinkingBudget() : 0);
        if (request.auxiliaryFields() != null) {
            String reasoning = request.auxiliaryFields()
                    .get("reasoning.max_completion_tokens");
            if (reasoning != null) {
                try {
                    requested = Math.max(requested,
                            Integer.parseInt(reasoning));
                } catch (NumberFormatException ignored) {
                    // Malformed value — use the existing requested amount.
                }
            }
        }
        return Math.max(configuredReserve, requested);
    }

    List<List<MessageEntry>> groupIntoTurns(
            List<MessageEntry> messages) {
        return ConversationHistoryCompressor.groupTurns(messages);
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

    /** Render source messages chronologically while keeping tool-call turns atomic.
     * The content classes determine retention, never conversation ordering. */
    private List<MessageEntry> renderWindow(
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

    /** Enforce the actual provider prompt budget after all injections and on
     * every model dispatch, including subsequent tool-loop iterations. */
    ChatCompletionRequest assembleRetrievalOnly(ChatCompletionRequest request, ProviderRoute route) {
        AssemblyContext context = buildContext(request, route);
        int budget = Math.min(ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens(),
                context.contextWindow() - context.reservedOutputTokens()
                        - TokenEstimator.estimate(request.messages())
                        - TokenEstimator.estimateToolDefinitions(request.tools()));
        ContentProvider provider = budget > 0 ? findApplicableProvider(ContentClass.RETRIEVED_KNOWLEDGE, context) : null;
        if (provider == null) {
            return request;
        }
        ContentBlock block = provider.provide(context, budget);
        String rejected = block.metadata().get(DocumentEvidence.REJECTED_AUX_KEY);
        if (block.messages().isEmpty() && rejected == null) {
            return request;
        }
        Map<String, String> aux = new java.util.HashMap<>(
                request.auxiliaryFields() == null ? Map.of() : request.auxiliaryFields());
        if (rejected != null) {
            aux.put(DocumentEvidence.REJECTED_AUX_KEY, rejected);
        }
        return new ChatCompletionRequest(request.modelIdentifier(),
                ai.evacortex.nyravio.llm.MessageInsertion.insertBeforeLastUser(request.messages(), block.messages()),
                request.streaming(), request.samplingParameters(), request.maxOutputTokens(), request.tools(),
                request.responseFormat(), request.thinkingBudget(), request.routingHints(), request.metadata(),
                Map.copyOf(aux));
    }

    public ChatCompletionRequest ensureWithinBudget(
            ChatCompletionRequest request, ProviderRoute route) {
        if (request.messages() == null || request.messages().isEmpty()) {
            return request;
        }
        int outputReserve = effectiveOutputReserve(
                request, properties.reservedOutputBudget());
        int budget = Math.max(0, resolveContextBudget(
                route.tenantId(), request.modelIdentifier(),
                request.auxiliaryFields() != null
                        ? request.auxiliaryFields().get("nyravio.resolved_model_id") : null)
                - outputReserve);
        int toolTokens = TokenEstimator.estimateToolDefinitions(request.tools());
        List<MessageEntry> messages = new ArrayList<>(request.messages());
        int used = TokenEstimator.estimate(messages) + toolTokens;
        if (used <= budget) {
            return request;
        }
        Map<ContentClass, List<MessageEntry>> classified = classifyMessages(messages);
        Set<MessageEntry> removed = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Map<MessageEntry, MessageEntry> replacements = new java.util.IdentityHashMap<>();
        for (ContentClass contentClass : ContentClass.droppableSortedByStabilityAsc()) {
            if (used <= budget) {
                break;
            }
            if (contentClass == ContentClass.RETRIEVED_KNOWLEDGE) {
                for (int i = 0; used > budget && i < messages.size(); i++) {
                    MessageEntry message = messages.get(i);
                    if (!removed.contains(message) && message.role() == LlmRole.TOOL && message.evidence() != null) {
                        var placeholder = new MessageEntry(LlmRole.TOOL, "Document evidence omitted.",
                                message.toolCallId(), null);
                        messages.set(i, placeholder);
                        replacements.put(message, placeholder);
                        used += TokenEstimator.estimateMessage(placeholder) - TokenEstimator.estimateMessage(message);
                    }
                }
            }
            List<MessageEntry> eligible = switch (contentClass) {
                case RETRIEVED_KNOWLEDGE -> messages.stream()
                        .filter(message -> RetrievedKnowledgeProvider.RETRIEVAL_BLOCK_NAME.equals(message.name())
                                || RetrievedKnowledgeProvider.RETRIEVAL_GUIDANCE_BLOCK_NAME.equals(message.name()))
                        .toList();
                case DURABLE_USER_FACTS -> messages.stream()
                        .filter(message -> DurableUserFactsProvider.MEMORY_BLOCK_NAME.equals(message.name())).toList();
                default -> classified.getOrDefault(contentClass, List.of());
            };
            List<List<MessageEntry>> units = contentClass == ContentClass.RETRIEVED_KNOWLEDGE
                    || contentClass == ContentClass.DURABLE_USER_FACTS ? List.of(eligible) : groupIntoTurns(eligible);
            for (List<MessageEntry> unit : units) {
                if (used <= budget) {
                    break;
                }
                for (MessageEntry message : unit) {
                    var retained = replacements.getOrDefault(message, message);
                    if (removed.add(retained)) {
                        used -= TokenEstimator.estimateMessage(retained);
                    }
                }
            }
        }
        messages.removeIf(removed::contains);
        used = TokenEstimator.estimate(messages) + toolTokens;
        int current = scanCurrentInteraction(messages, scanBaseInstructions(messages));
        // Preserve tool-call IDs and roles while bounding untrusted tool output.
        for (int i = current; used > budget && i < messages.size(); i++) {
            MessageEntry entry = messages.get(i);
            if (entry.role() == LlmRole.TOOL && entry.content() != null) {
                if (entry.evidence() != null) {
                    messages.set(i, new MessageEntry(LlmRole.TOOL,
                            "Document evidence omitted to fit the context budget.", entry.toolCallId(), null));
                    used = TokenEstimator.estimate(messages) + toolTokens;
                    continue;
                }
                int cost = TokenEstimator.estimateMessage(entry);
                int desired = Math.max(24, cost - (used - budget));
                String shortened = ConversationHistoryCompressor.trimMessage(
                        entry.content(), desired);
                messages.set(i, new MessageEntry(entry.role(), shortened,
                        entry.toolCallId(), entry.toolCalls(),
                        null, entry.name()));
                used = TokenEstimator.estimate(messages) + toolTokens;
            }
        }
        if (used > budget) {
            throw new IllegalArgumentException(
                    "Prompt exceeds the model context budget after retaining required content");
        }
        Map<String, String> aux = request.auxiliaryFields();
        if (aux != null && aux.containsKey(MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY)
                && messages.stream().noneMatch(message -> DurableUserFactsProvider.MEMORY_BLOCK_NAME.equals(message.name()))) {
            Map<String, String> updated = new java.util.HashMap<>(aux);
            var excluded = new java.util.HashSet<>(MemoryFactRevalidationStage.parseExcludedIds(
                    updated.get(MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY)));
            excluded.addAll(MemoryFactRevalidationStage.parseFactIds(
                    updated.remove(MemoryFactRevalidationStage.FACT_IDS_AUX_KEY)).keySet());
            updated.put(MemoryFactRevalidationStage.EXCLUDED_FACT_IDS_AUX_KEY, String.join(",", excluded));
            updated.remove(MemoryFactRevalidationStage.MEMORY_COUNT_AUX_KEY);
            aux = Map.copyOf(updated);
        }
        return new ChatCompletionRequest(request.modelIdentifier(),
                List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(),
                request.tools(), request.responseFormat(), request.thinkingBudget(),
                request.routingHints(), request.metadata(), aux);
    }

    String compressionNote(PressureMode mode) {
        return switch (mode) {
            case SOFT_COMPRESSION -> null;
            case HARD_COMPRESSION -> HARD_COMPRESSION_NOTE;
            case EMERGENCY -> EMERGENCY_NOTE;
            case NORMAL -> null;
        };
    }

    /**
     * Builds the full base instructions by calling the BASE_INSTRUCTIONS
     * provider (if registered) and merging with classified system/developer
     * messages. Called before planning so the cost is accurately measured.
     */
    private List<MessageEntry> buildFullBaseInstructions(
            Map<ContentClass, List<MessageEntry>> classified,
            AssemblyContext context) {
        List<MessageEntry> inherited = classified.getOrDefault(
                ContentClass.BASE_INSTRUCTIONS, List.of());
        ContentProvider provider =
                findProvider(ContentClass.BASE_INSTRUCTIONS);
        if (provider == null) {
            return inherited;
        }
        try {
            ContentBlock provided = provider.provide(context,
                    ContentClass.BASE_INSTRUCTIONS.hardCapTokens());
            if (provided.messages().isEmpty()) {
                return inherited;
            }
            List<MessageEntry> merged =
                    new ArrayList<>(provided.messages());
            merged.addAll(inherited);
            return List.copyOf(merged);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Required system instruction provider failed", e);
        }
    }

    /**
     * Estimates the worst-case token cost of a runtime note (hard
     * compression or emergency) for accurate nonDroppableCost accounting.
     */
    int estimateMaxRuntimeNotesCost() {
        MessageEntry hardNote = new MessageEntry(
                LlmRole.DEVELOPER, HARD_COMPRESSION_NOTE,
                null, null);
        MessageEntry emergNote = new MessageEntry(
                LlmRole.DEVELOPER, EMERGENCY_NOTE,
                null, null);
        return Math.max(
                TokenEstimator.estimateMessage(hardNote),
                TokenEstimator.estimateMessage(emergNote));
    }

    /**
     * Builds a demand map with measured token counts for droppable classes.
     * Classes with classified messages use measured estimates; classes with
     * only an applicable provider use the class default as a bounded
     * estimate. Disabled providers are excluded to prevent artificial
     * demand inflation.
     */
    private Map<ContentClass, Integer> buildDemandMap(
            Map<ContentClass, List<MessageEntry>> classified,
            AssemblyContext context) {
        Map<ContentClass, Integer> demand =
                new EnumMap<>(ContentClass.class);
        for (ContentClass cc : ContentClass.values()) {
            if (!cc.droppable()) {
                continue;
            }
            List<MessageEntry> msgs =
                    classified.getOrDefault(cc, List.of());
            if (!msgs.isEmpty()) {
                demand.put(cc, TokenEstimator.estimate(msgs));
            } else if (findApplicableProvider(cc, context) != null) {
                demand.put(cc, cc.defaultBudgetTokens());
            }
        }
        return demand;
    }

    private ContentProvider findApplicableProvider(
            ContentClass cc, AssemblyContext context) {
        ContentProvider provider = findProvider(cc);
        if (provider == null) {
            return null;
        }
        try {
            if (provider.isApplicable(context)) {
                return provider;
            }
        } catch (Exception e) {
            log.warn("Provider applicability check failed for {}: {}",
                    cc, e.getMessage());
        }
        return null;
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
