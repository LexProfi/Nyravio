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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.context.DurableUserFactsProvider;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.MessageInsertion;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class MemoryToolInstructionStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryToolInstructionStage.class);

    static final int PRIORITY = 11;
    static final Set<String> MEMORY_TOOL_NAMES = Set.of("remember", "forget");

    private final MemoryModuleConfigResolver configResolver;
    private final MemoryOperationPolicy operationPolicy;
    private final PersonalMemoryService memoryService;
    private final MemoryUsageAccountingService usageAccountingService;

    public MemoryToolInstructionStage(MemoryModuleConfigResolver configResolver,
                                      MemoryOperationPolicy operationPolicy,
                                      PersonalMemoryService memoryService,
                                      MemoryUsageAccountingService usageAccountingService) {
        this.configResolver = configResolver;
        this.operationPolicy = operationPolicy;
        this.memoryService = memoryService;
        this.usageAccountingService = usageAccountingService;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                              ProviderRoute route) {
        if (!hasMemoryTools(request.tools())) {
            return request;
        }

        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;

        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkAutoExtraction(route.tenantId(), chatId);

        if (!policy.allowed()) {
            return stripMemoryTools(request);
        }

        MemoryModuleConfig config = configResolver.resolve(route.tenantId());

        List<MessageEntry> messages = MessageInsertion.insertAfterLastSystem(
                request.messages(),
                new MessageEntry(LlmRole.DEVELOPER,
                        config.memoryToolInstruction(), null, null));

        return rebuild(request, messages, request.tools());
    }

    private ChatCompletionRequest stripMemoryTools(ChatCompletionRequest request) {
        return rebuild(request, request.messages(), filterOutMemoryTools(request.tools()));
    }

    private static List<ToolDefinition> filterOutMemoryTools(List<ToolDefinition> tools) {
        return tools.stream()
                .filter(t -> !MEMORY_TOOL_NAMES.contains(t.name()))
                .toList();
    }

    private static ChatCompletionRequest rebuild(ChatCompletionRequest src,
                                                  List<MessageEntry> messages,
                                                  List<ToolDefinition> tools) {
        return new ChatCompletionRequest(
                src.modelIdentifier(), messages, src.streaming(),
                src.samplingParameters(), src.maxOutputTokens(), tools,
                src.responseFormat(), src.thinkingBudget(), src.routingHints(),
                src.metadata(), src.auxiliaryFields());
    }

    static boolean hasMemoryTools(List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return false;
        }
        for (ToolDefinition tool : tools) {
            if (MEMORY_TOOL_NAMES.contains(tool.name())) {
                return true;
            }
        }
        return false;
    }

    // ── In-flight recheck ──────────────────────────────────────────────

    static final String AUX_MEMORY_FACTS_COUNT = "nyravio.memory_facts_count";
    static final String AUX_MEMORY_FACT_IDS = "nyravio.memory_fact_ids";

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                      ProviderRoute route) {
        try {
            return recheckAssembledFacts(request, route);
        } catch (Exception e) {
            log.warn("In-flight memory recheck failed, removing unverified memory "
                    + "(fail-closed): {}", e.getMessage());
            return removeUnverifiedMemory(request);
        }
    }

    private ChatCompletionRequest recheckAssembledFacts(ChatCompletionRequest request,
                                                         ProviderRoute route) {
        RequestMetadata meta = request.metadata();
        if (meta == null || meta.userId() == null || meta.userId().isBlank()) {
            return removeUnverifiedMemory(request);
        }

        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;

        MemoryModuleConfig config = configResolver.resolve(route.tenantId());

        MemoryOperationPolicy.PolicyResult recallPolicy =
                operationPolicy.checkAutoRecall(route.tenantId(), chatId);

        MemoryOperationPolicy.PolicyResult toolPolicy =
                operationPolicy.checkAutoExtraction(route.tenantId(), chatId);

        boolean recallAllowed = recallPolicy.allowed();
        boolean toolsAllowed = toolPolicy.allowed();

        if (!recallAllowed && !toolsAllowed) {
            int memIdx = findMemoryFactsMessageIndex(request.messages());
            List<MessageEntry> messages = memIdx >= 0
                    ? withoutIndex(request.messages(), memIdx)
                    : request.messages();
            Map<String, String> aux = updatedAuxiliaryFields(request.auxiliaryFields(), 0);
            List<ToolDefinition> tools = hasMemoryTools(request.tools())
                    ? filterOutMemoryTools(request.tools())
                    : request.tools();
            return rebuildWithAux(request, messages, tools, aux);
        }

        if (!recallAllowed) {
            int memIdx = findMemoryFactsMessageIndex(request.messages());
            List<MessageEntry> messages = memIdx >= 0
                    ? withoutIndex(request.messages(), memIdx)
                    : request.messages();
            Map<String, String> aux = updatedAuxiliaryFields(request.auxiliaryFields(), 0);
            return rebuildWithAux(request, messages, request.tools(), aux);
        }

        boolean toolsStripped = !toolsAllowed && hasMemoryTools(request.tools());
        ChatCompletionRequest effective = toolsStripped
                ? rebuildWithAux(request, request.messages(),
                        filterOutMemoryTools(request.tools()),
                        request.auxiliaryFields())
                : request;

        List<AssembledFactRef> assembledRefs = readAssembledFactRefs(effective);
        List<String> assembledIds = assembledRefs.stream()
                .map(AssembledFactRef::id).toList();

        if (assembledIds.isEmpty()) {
            // Server-owned metadata without a usable selection cannot authorize
            // a memory block. Normal user-authored messages are left alone.
            if (hasMemorySelectionMetadata(effective)) {
                int memIdx = findMemoryFactsMessageIndex(effective.messages());
                return memIdx >= 0
                        ? rebuildWithoutMemory(effective, memIdx)
                        : clearMemoryAuxFields(effective);
            }
            return effective;
        }

        List<UserFact> verifiedFacts = memoryService.verifyActiveByIds(
                route.tenantId(), meta.userId(), meta.projectId(), assembledIds);

        int memIdx = findMemoryFactsMessageIndex(effective.messages());

        if (verifiedFacts.isEmpty()) {
            return memIdx >= 0
                    ? rebuildWithoutMemory(effective, memIdx)
                    : clearMemoryAuxFields(effective);
        }

        if (factsMatchAssembled(verifiedFacts, assembledRefs)) {
            return effective;
        }

        if (memIdx < 0) {
            return clearMemoryAuxFields(effective);
        }

        // Exclude facts whose version changed since assembly — do not substitute.
        // The model has not seen the new version, so dispatching it would be unsound.
        Map<String, Long> assembledVersions = new HashMap<>(assembledRefs.size());
        for (AssembledFactRef ref : assembledRefs) {
            assembledVersions.put(ref.id(), ref.version());
        }
        List<UserFact> unchangedFacts = verifiedFacts.stream()
                .filter(f -> {
                    Long expectedVersion = assembledVersions.get(f.getId());
                    return expectedVersion != null && expectedVersion >= 0
                            && expectedVersion == f.getVersion();
                })
                .toList();

        if (unchangedFacts.isEmpty()) {
            return rebuildWithoutMemory(effective, memIdx);
        }

        String newBody = DurableUserFactsProvider.formatFactBlock(unchangedFacts, config);
        return rebuildWithReplacedMemory(effective, memIdx, newBody, unchangedFacts);
    }

    private ChatCompletionRequest rebuildForDisabledConfig(
            ChatCompletionRequest request, int memIdx, MemoryModuleConfig config) {
        List<MessageEntry> messages = memIdx >= 0
                ? withoutIndex(request.messages(), memIdx)
                : request.messages();
        // Always clear memory aux fields when config is disabled,
        // regardless of whether the memory message was found.
        boolean hadMemoryAux = request.auxiliaryFields() != null
                && (request.auxiliaryFields().containsKey(AUX_MEMORY_FACTS_COUNT)
                    || request.auxiliaryFields().containsKey(AUX_MEMORY_FACT_IDS));
        Map<String, String> aux = hadMemoryAux
                ? updatedAuxiliaryFields(request.auxiliaryFields(), 0)
                : request.auxiliaryFields();
        List<ToolDefinition> tools =
                (!config.enabled() || !config.toolExposureEnabled())
                        && hasMemoryTools(request.tools())
                        ? filterOutMemoryTools(request.tools())
                        : request.tools();
        if (messages == request.messages() && tools == request.tools()
                && aux == request.auxiliaryFields()) {
            return request;
        }
        return rebuildWithAux(request, messages, tools, aux);
    }

    private static boolean hasMemorySelectionMetadata(ChatCompletionRequest request) {
        return request.auxiliaryFields() != null
                && (request.auxiliaryFields().containsKey(AUX_MEMORY_FACTS_COUNT)
                    || request.auxiliaryFields().containsKey(AUX_MEMORY_FACT_IDS));
    }

    private static ChatCompletionRequest removeUnverifiedMemory(ChatCompletionRequest request) {
        boolean selected = hasMemorySelectionMetadata(request);
        int memIdx = selected ? findMemoryFactsMessageIndex(request.messages()) : -1;
        boolean stripTools = hasMemoryTools(request.tools());
        if (!selected && !stripTools) {
            return request;
        }
        List<MessageEntry> messages = memIdx >= 0
                ? withoutIndex(request.messages(), memIdx)
                : request.messages();
        List<ToolDefinition> tools = stripTools
                ? filterOutMemoryTools(request.tools())
                : request.tools();
        return rebuildWithAux(request, messages, tools,
                selected ? updatedAuxiliaryFields(request.auxiliaryFields(), 0)
                        : request.auxiliaryFields());
    }

    record AssembledFactRef(String id, long version) {}

    static List<AssembledFactRef> readAssembledFactRefs(ChatCompletionRequest request) {
        if (request.auxiliaryFields() == null) {
            return List.of();
        }
        String idsStr = request.auxiliaryFields().get(AUX_MEMORY_FACT_IDS);
        if (idsStr == null || idsStr.isBlank()) {
            return List.of();
        }
        String[] parts = idsStr.split(",");
        List<AssembledFactRef> refs = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            int colon = part.lastIndexOf(':');
            if (colon > 0 && colon < part.length() - 1) {
                try {
                    refs.add(new AssembledFactRef(
                            part.substring(0, colon),
                            Long.parseLong(part.substring(colon + 1))));
                    continue;
                } catch (NumberFormatException ignored) {
                    // fall through to id-only
                }
            }
            refs.add(new AssembledFactRef(part, -1));
        }
        return refs;
    }

    static List<String> readAssembledFactIds(ChatCompletionRequest request) {
        return readAssembledFactRefs(request).stream()
                .map(AssembledFactRef::id)
                .toList();
    }

    private static boolean factsMatchAssembled(List<UserFact> verified,
                                                 List<AssembledFactRef> assembled) {
        if (verified.size() != assembled.size()) {
            return false;
        }
        Map<String, Long> assembledVersions = new HashMap<>(assembled.size());
        for (AssembledFactRef ref : assembled) {
            assembledVersions.put(ref.id(), ref.version());
        }
        for (UserFact fact : verified) {
            Long expectedVersion = assembledVersions.get(fact.getId());
            if (expectedVersion == null) {
                return false;
            }
            // Fail-closed: legacy version -1 triggers recheck instead of skip.
            if (expectedVersion < 0 || expectedVersion != fact.getVersion()) {
                return false;
            }
        }
        return true;
    }

    static int findMemoryFactsMessageIndex(List<MessageEntry> messages) {
        for (int i = 0; i < messages.size(); i++) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER && msg.content() != null
                    && msg.content().startsWith(
                            DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX)
                    && msg.content().contains(DurableUserFactsProvider.FACTS_BEGIN)) {
                return i;
            }
        }
        return -1;
    }

    static int readAssembledFactsCount(ChatCompletionRequest request) {
        if (request.auxiliaryFields() == null) {
            return 0;
        }
        String countStr = request.auxiliaryFields().get(AUX_MEMORY_FACTS_COUNT);
        if (countStr == null) {
            return 0;
        }
        try {
            return Integer.parseInt(countStr);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<MessageEntry> withoutIndex(
            List<MessageEntry> messages, int index) {
        List<MessageEntry> result = new ArrayList<>(messages);
        result.remove(index);
        return result;
    }

    private static Map<String, String> updatedAuxiliaryFields(
            Map<String, String> original, int factsCount) {
        return updatedAuxiliaryFields(original, factsCount, null);
    }

    private static Map<String, String> updatedAuxiliaryFields(
            Map<String, String> original, int factsCount, List<UserFact> verifiedFacts) {
        Map<String, String> aux = original != null
                ? new HashMap<>(original) : new HashMap<>();
        if (factsCount > 0) {
            aux.put(AUX_MEMORY_FACTS_COUNT, String.valueOf(factsCount));
        } else {
            aux.remove(AUX_MEMORY_FACTS_COUNT);
            aux.remove(AUX_MEMORY_FACT_IDS);
        }
        if (verifiedFacts != null && !verifiedFacts.isEmpty()) {
            String ids = verifiedFacts.stream()
                    .map(f -> f.getId() + ":" + f.getVersion())
                    .collect(java.util.stream.Collectors.joining(","));
            aux.put(AUX_MEMORY_FACT_IDS, ids);
        }
        return aux;
    }

    private static ChatCompletionRequest clearMemoryAuxFields(ChatCompletionRequest src) {
        Map<String, String> aux = updatedAuxiliaryFields(src.auxiliaryFields(), 0);
        return rebuildWithAux(src, src.messages(), src.tools(), aux);
    }

    private static ChatCompletionRequest rebuildWithoutMemory(
            ChatCompletionRequest src, int memoryMessageIndex) {
        List<MessageEntry> messages = withoutIndex(
                src.messages(), memoryMessageIndex);
        Map<String, String> aux = updatedAuxiliaryFields(
                src.auxiliaryFields(), 0);
        return rebuildWithAux(src, messages, src.tools(), aux);
    }

    private static ChatCompletionRequest rebuildWithReplacedMemory(
            ChatCompletionRequest src, int memoryMessageIndex,
            String newContent, List<UserFact> verifiedFacts) {
        List<MessageEntry> messages = new ArrayList<>(src.messages());
        MessageEntry old = messages.get(memoryMessageIndex);
        messages.set(memoryMessageIndex,
                new MessageEntry(old.role(), newContent, null, null));
        Map<String, String> aux = updatedAuxiliaryFields(
                src.auxiliaryFields(), verifiedFacts.size(), verifiedFacts);
        return rebuildWithAux(src, messages, src.tools(), aux);
    }

    private static ChatCompletionRequest rebuildWithAux(
            ChatCompletionRequest src, List<MessageEntry> messages,
            List<ToolDefinition> tools, Map<String, String> auxiliaryFields) {
        return new ChatCompletionRequest(
                src.modelIdentifier(), messages, src.streaming(),
                src.samplingParameters(), src.maxOutputTokens(), tools,
                src.responseFormat(), src.thinkingBudget(), src.routingHints(),
                src.metadata(), auxiliaryFields);
    }

    /**
     * Records usage of dispatched memory facts after confirmed provider acceptance.
     * Called from the dispatch pipeline when the provider's initial response
     * (streaming) or successful HTTP response (non-streaming) is received.
     */
    public void recordDispatchedUsage(ChatCompletionRequest request, String requestId) {
        if (request.auxiliaryFields() == null || requestId == null) {
            return;
        }
        String factIdsField = request.auxiliaryFields().get(AUX_MEMORY_FACT_IDS);
        if (factIdsField == null || factIdsField.isBlank()) {
            return;
        }
        List<MemoryUsageAccountingService.FactRevision> revisions =
                MemoryUsageAccountingService.parseDispatchedRevisions(factIdsField);
        if (!revisions.isEmpty()) {
            usageAccountingService.recordUsage(requestId, revisions);
        }
    }
}
