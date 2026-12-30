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
import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import ai.evacortex.nyravio.llm.PromptPipeline;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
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
            "Some context may be missing. Use available evidence and preserve the requested format.";
    static final String EMERGENCY_NOTE =
            "Context is severely reduced. Do not infer missing history or evidence. Preserve the requested format.";
    static final String UNKNOWN_MODEL = "unknown";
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

        PromptPipeline.checkInterrupted();
        var prepared = prepare(request, route);
        request = prepared.request();
        if (request.isBackgroundTask()) return request;
        AssemblyContext context = prepared.context();

        Map<ContentClass, List<MessageEntry>> classified =
                classifyMessages(request.messages());

        List<MessageEntry> fullBaseInstructions =
                classified.getOrDefault(ContentClass.BASE_INSTRUCTIONS, List.of());
        int baseTokens = TokenEstimator.estimate(fullBaseInstructions);
        int currentTokens = TokenEstimator.estimate(
                classified.getOrDefault(
                        ContentClass.CURRENT_INTERACTION, List.of()));
        int runtimeNotesCost = estimateMaxRuntimeNotesCost();
        int nonDroppableCost =
                baseTokens + currentTokens + runtimeNotesCost;

        int toolDescriptionTokens =
                TokenEstimator.estimateToolDefinitions(request.tools()) + formatTokens(request);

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

        List<MessageEntry> assembled = ConversationHistory.renderWindow(blocks, request.messages());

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

    private record Prepared(ChatCompletionRequest request, AssemblyContext context) {}

    private Prepared prepare(
            ChatCompletionRequest request, ProviderRoute route) {

        RequestMetadata metadata = request.metadata();
        String userId = metadata != null ? metadata.userId() : null;
        String projectId = metadata != null
                ? metadata.projectId() : null;
        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;
        String resolvedModelId = request.auxiliaryFields() != null
                ? request.auxiliaryFields()
                        .get(PipelineRequestKeys.RESOLVED_MODEL_ID) : null;

        int effectiveContextBudget = resolveContextBudget(
                route.tenantId(), request.modelIdentifier(),
                resolvedModelId);

        request = limitOutput(request, effectiveContextBudget);
        int effectiveOutputReserve = reserve(request, effectiveContextBudget, route);
        request = fitSelection(request, effectiveContextBudget - effectiveOutputReserve
                - formatTokens(request) - route.continuationTokens(TokenEstimator::estimate));

        String currentQuery = extractLastUserMessage(
                request.messages());

        var recall = recallQuery(request.messages());
        var context = new AssemblyContext(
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
                                ai.evacortex.nyravio.corpus.KnowledgeRetrievalModeResolver.REQUEST_MODE),
                recall.current(), recall.topic());
        return new Prepared(request, context);
    }

    /**
     * Extracts the content of the last genuine USER message from the
     * request. Service-injected USER messages are skipped.
     */
    static ai.evacortex.nyravio.memory.MemoryTerms.Query recallQuery(List<MessageEntry> messages) {
        String query = null;
        String topic = "";
        for (int i = messages == null ? -1 : messages.size() - 1; i >= 0; i--) {
            var message = messages.get(i);
            if (message.role() != LlmRole.USER || ConversationHistory.isServiceContent(message)) continue;
            String text = message.content();
            if (text == null || text.isBlank() || text.codePoints().noneMatch(Character::isLetter)) break;
            if (query != null) {
                topic = text.substring(0, text.offsetByCodePoints(0, Math.min(256, text.codePointCount(0, text.length()))));
                break;
            }
            query = text;
        }
        return new ai.evacortex.nyravio.memory.MemoryTerms.Query(query == null ? "" : query, topic);
    }

    private String extractLastUserMessage(List<MessageEntry> messages) {
        if (messages == null) {
            return null;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER
                    && !ConversationHistory.isServiceContent(msg)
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
                        return properties.effectiveWindow(window);
                    }
                }
            } catch (Exception e) {
                PromptPipeline.preserveContextCancellation(e);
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
            PromptPipeline.preserveContextCancellation(e);
            log.debug("Failed to resolve model context window"
                    + " for {}: {}", modelIdentifier, e.getMessage());
            return globalBudget;
        }
    }

    Map<ContentClass, List<MessageEntry>> classifyMessages(
            List<MessageEntry> messages) {
        return ConversationHistory.classify(messages, properties.recentHistoryTurnLimit());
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
                    PromptPipeline.checkInterrupted();
                    ContentBlock provided =
                            provider.provide(context, budget);
                    PromptPipeline.checkInterrupted();
                    blocks.add(provided);
                } catch (Exception e) {
                    PromptPipeline.preserveContextCancellation(e);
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
                    ContextBlockTrimmer.trim(cc, fullMessages, expandedBudget, properties);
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
                ContextBlockTrimmer.trim(cc, messages, budget, properties);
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
                    LlmRole.DEVELOPER, note, null, null, null, null, null,
                    MessageEntry.InstructionOrigin.CONTEXT_PRESSURE);
            List<MessageEntry> messages = List.of(noteMessage);
            int tokens = TokenEstimator.estimate(messages);
            return new ContentBlock(ContentClass.RUNTIME_NOTES,
                    messages, tokens, 1, 1.0, null, true);
        }
        return new ContentBlock(ContentClass.RUNTIME_NOTES,
                List.of(), 0, 0, 0.0, null, false);
    }

    private static final String AUTOMATIC_BASE = "nyravio.automatic_output_base";

    private ChatCompletionRequest limitOutput(ChatCompletionRequest request, int window) {
        String declared = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get(PipelineRequestKeys.MODEL_OUTPUT_LIMIT);
        int ceiling = declared == null ? Integer.MAX_VALUE : Integer.parseInt(declared);
        Integer asked = request.maxOutputTokens();
        int limit;
        if (asked != null) {
            if (asked <= 0) throw new IllegalArgumentException("Output limit must be positive");
            limit = Math.min(asked, ceiling);
        } else {
            // A registration is a ceiling, not a request to generate that much.
            limit = Math.min(ceiling, properties.automaticOutput(window));
        }
        var aux = request.auxiliaryFields();
        boolean elastic = asked == null && declared != null && request.responseFormat() == null
                && !request.isBackgroundTask() && aux.get("chat_id") != null
                && aux.get(PipelineRequestKeys.RESOLVED_MODEL_ID) != null
                && properties.automaticMaximum(window, ceiling) > limit;
        // Only assembly can mark an omitted limit. Never trust a caller-supplied marker.
        if (elastic || aux != null && aux.containsKey(AUTOMATIC_BASE)) {
            var updated = new java.util.HashMap<>(aux);
            if (elastic) updated.put(AUTOMATIC_BASE, Integer.toString(limit));
            else updated.remove(AUTOMATIC_BASE);
            aux = Map.copyOf(updated);
        }
        return withLimit(request, limit, aux);
    }

    private static ChatCompletionRequest withLimit(ChatCompletionRequest request, int limit, Map<String, String> aux) {
        if (aux == request.auxiliaryFields() && Integer.valueOf(limit).equals(request.maxOutputTokens())) return request;
        return new ChatCompletionRequest(request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), limit, request.tools(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), aux);
    }

    // A continuation carries the previous wire limit. Only the original reserve is protected.
    ChatCompletionRequest resetHeadroom(ChatCompletionRequest request) {
        var aux = request.auxiliaryFields();
        if (aux == null || !aux.containsKey(AUTOMATIC_BASE)) return request;
        return withLimit(request, Integer.parseInt(aux.get(AUTOMATIC_BASE)), aux);
    }

    private ChatCompletionRequest useHeadroom(ChatCompletionRequest request, int spare) {
        var aux = request.auxiliaryFields();
        if (aux == null || !aux.containsKey(AUTOMATIC_BASE) || spare <= 0) return request;
        String checked = aux.get(PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW);
        if (checked == null || checked.isEmpty()) return request;
        int maximum = properties.automaticMaximum(Integer.parseInt(checked),
                Integer.valueOf(aux.get(PipelineRequestKeys.MODEL_OUTPUT_LIMIT)));
        int base = request.maxOutputTokens();
        return withLimit(request, base + Math.min(spare, Math.max(0, maximum - base)), aux);
    }

    private int reserve(ChatCompletionRequest request, int window, ProviderRoute route) {
        boolean limited = request.maxOutputTokens() != null;
        int floor = properties.reserveFloor();
        if (!limited) floor = Math.max(floor, properties.automaticOutput(window));
        // Native generation limits include reasoning. Keep a conservative
        // separate reservation for unknown and legacy compatible transports.
        if (limited && request.includesThinkingInOutput(route)) {
            return Math.max(floor, request.maxOutputTokens());
        }
        return effectiveOutputReserve(request, floor);
    }

    static int effectiveOutputReserve(ChatCompletionRequest request,
                                       int configuredReserve) {
        long output = request.maxOutputTokens() == null ? 0L : Math.max(0, request.maxOutputTokens());
        long thinking = request.thinkingBudget() == null ? 0L : Math.max(0, request.thinkingBudget());
        return (int) Math.min(Integer.MAX_VALUE, Math.max(configuredReserve, output + thinking));
    }

    List<List<MessageEntry>> groupIntoTurns(
            List<MessageEntry> messages) {
        return ConversationHistory.groupTurns(messages);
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

    /** Enforce the actual provider prompt budget after all injections and on
     * every model dispatch, including subsequent tool-loop iterations. */
    ChatCompletionRequest assembleRetrievalOnly(ChatCompletionRequest request, ProviderRoute route) {
        PromptPipeline.checkInterrupted();
        var prepared = prepare(request, route);
        request = prepared.request();
        if (request.isBackgroundTask()) return request;
        AssemblyContext context = prepared.context();
        int budget = Math.min(ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens(),
                context.contextWindow() - context.reservedOutputTokens()
                        - TokenEstimator.estimate(request.messages())
                        - TokenEstimator.estimateToolDefinitions(request.tools()) - formatTokens(request));
        ContentProvider provider = budget > 0 ? findApplicableProvider(ContentClass.RETRIEVED_KNOWLEDGE, context) : null;
        if (provider == null) {
            return request;
        }
        ContentBlock block;
        try {
            block = provider.provide(context, budget);
            PromptPipeline.checkInterrupted();
        } catch (Exception e) {
            PromptPipeline.preserveContextCancellation(e);
            throw e;
        }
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
        request = resetHeadroom(request);
        int budget = inputBudget(request, route);
        return fitInput(request, budget);
    }

    public int inputBudget(ChatCompletionRequest request, ProviderRoute route) {
        var auxiliary = request.auxiliaryFields();
        String checkedWindow = auxiliary == null ? null : auxiliary.get(PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW);
        int window;
        if (checkedWindow != null) {
            int declared = checkedWindow.isEmpty() ? 0 : Integer.parseInt(checkedWindow);
            window = properties.effectiveWindow(declared);
        } else {
            window = resolveContextBudget(route.tenantId(), request.modelIdentifier(),
                    auxiliary == null ? null : auxiliary.get(PipelineRequestKeys.RESOLVED_MODEL_ID));
        }
        return (int) Math.max(0L, (long) window - reserve(request, window, route)
                - route.continuationTokens(TokenEstimator::estimate) - formatTokens(request));
    }

    // Reserve the largest native envelope and the raw schema independently of output tokens.
    private static int formatTokens(ChatCompletionRequest request) {
        var format = request.responseFormat();
        if (format == null) return 0;
        return TokenEstimator.estimate("""
                {"response_format":{"type":"json_schema","json_schema":{"name":"response","strict":true,"schema":{}}}}
                """) + TokenEstimator.estimate(format.schema());
    }

    /** Fit the selected source before planning. A shortened prefix proves only the transmitted range. */
    private ChatCompletionRequest fitSelection(ChatCompletionRequest request, int budget) {
        var selected = request.messages().stream()
                .filter(m -> m.origin() == MessageEntry.InstructionOrigin.CANVAS && m.canvas().size() == 1)
                .findFirst().orElse(null);
        if (selected == null) return request;
        var groups = classifyMessages(request.messages());
        int available = budget - TokenEstimator.estimateToolDefinitions(request.tools()) - estimateMaxRuntimeNotesCost();
        for (var group : List.of(ContentClass.BASE_INSTRUCTIONS, ContentClass.CURRENT_INTERACTION)) {
            for (var message : groups.getOrDefault(group, List.of())) {
                if (message != selected) available -= TokenEstimator.estimateMessage(message);
            }
        }
        int cost = TokenEstimator.estimateMessage(selected);
        if (cost <= available) return request;
        var range = selected.canvas().getFirst();
        String text = selected.content();
        int start = text.indexOf('>') + 1;
        if (start == 0) return request;
        int count = range.end();
        var messages = new ArrayList<>(request.messages());
        while (count > 0) {
            count = (int) ((long) count * Math.max(0, available - 64) / cost);
            String body = text.substring(0, text.offsetByCodePoints(start, count))
                    + "</antArtifact>\n" + MessageEntry.CanvasRange.notice(count, range.length());
            var partial = new MessageEntry(selected.role(), body, null, null, null, selected.name(), null,
                    selected.origin(), List.of(new MessageEntry.CanvasRange(range.identifier(), range.version(),
                            0, count, range.length(), range.historical()))).withDependencies(selected.dependencies());
            cost = TokenEstimator.estimateMessage(partial);
            if (cost <= available || count == 0) {
                messages.set(messages.indexOf(selected), partial);
                break;
            }
        }
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), request.tools(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    ChatCompletionRequest fitInput(ChatCompletionRequest request, int budget) {
        int toolTokens = TokenEstimator.estimateToolDefinitions(request.tools());
        List<MessageEntry> messages = new ArrayList<>(request.messages());
        int used = TokenEstimator.estimate(messages) + toolTokens;
        if (used <= budget) {
            return useHeadroom(request, budget - used);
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
        int current = ConversationHistory.scanCurrentInteraction(messages, ConversationHistory.scanBaseInstructions(messages));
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
                // Never split a structured result or lose its continuation cursor.
                // Try other text first. The final guard rejects an oversized required turn.
                String body = entry.content().strip();
                if ((entry.name() != null && entry.name().startsWith(PipelineRequestKeys.WORKSPACE_RESULT_PREFIX))
                        || (body.startsWith("{") && body.endsWith("}"))
                        || (body.startsWith("[") && body.endsWith("]"))) {
                    continue;
                }
                int cost = TokenEstimator.estimateMessage(entry);
                int desired = Math.max(24, cost - (used - budget));
                String shortened = ConversationHistoryCompressor.trimMessage(
                        entry.content(), desired);
                messages.set(i, new MessageEntry(entry.role(), shortened,
                        entry.toolCallId(), entry.toolCalls(),
                        null, entry.name()).withDependencies(entry.dependencies()));
                used = TokenEstimator.estimate(messages) + toolTokens;
            }
        }
        if (used > budget) {
            throw new ai.evacortex.nyravio.llm.PromptPipeline.BudgetExceeded(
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
            PromptPipeline.checkInterrupted();
            boolean applicable = provider.isApplicable(context);
            PromptPipeline.checkInterrupted();
            if (applicable) {
                return provider;
            }
        } catch (Exception e) {
            PromptPipeline.preserveContextCancellation(e);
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
                decisions, context.resolvedModelId(), context.tenantId());

        telemetryBuffer.add(record);
    }
}
