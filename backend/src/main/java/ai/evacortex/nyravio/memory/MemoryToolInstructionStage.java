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

import ai.evacortex.nyravio.chat.ThreadRepository;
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
    private final ThreadRepository threadRepository;
    private final PersonalMemoryService memoryService;

    public MemoryToolInstructionStage(MemoryModuleConfigResolver configResolver,
                                      ThreadRepository threadRepository,
                                      PersonalMemoryService memoryService) {
        this.configResolver = configResolver;
        this.threadRepository = threadRepository;
        this.memoryService = memoryService;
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

        MemoryModuleConfig config = configResolver.resolve(route.tenantId());

        if (!config.enabled() || !config.toolExposureEnabled()) {
            return stripMemoryTools(request);
        }

        if (isMemoryExtractionDisabledForThread(request, route.tenantId())) {
            return stripMemoryTools(request);
        }

        List<MessageEntry> messages = MessageInsertion.insertAfterLastSystem(
                request.messages(),
                new MessageEntry(LlmRole.DEVELOPER,
                        config.memoryToolInstruction(), null, null));

        return rebuild(request, messages, request.tools());
    }

    private boolean isMemoryExtractionDisabledForThread(ChatCompletionRequest request,
                                                         String tenantId) {
        if (request.auxiliaryFields() == null) {
            return false;
        }
        String chatId = request.auxiliaryFields().get("chat_id");
        if (chatId == null || chatId.isBlank()) {
            return false;
        }
        try {
            return threadRepository.findByIdAndTenantId(chatId, tenantId)
                    .map(thread -> !thread.isMemoryExtractionEnabled())
                    .orElse(false);
        } catch (Exception e) {
            log.warn("Failed to check memory extraction toggle for thread={}, "
                    + "disabling extraction (fail-closed): {}",
                    chatId, e.getMessage());
            return true;
        }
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

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                      ProviderRoute route) {
        if (!containsToolResultMessages(request.messages())) {
            return request;
        }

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
        int memIdx = findMemoryFactsMessageIndex(request.messages());

        RequestMetadata meta = request.metadata();
        if (meta == null || meta.userId() == null) {
            return request;
        }

        MemoryModuleConfig config = configResolver.resolve(route.tenantId());

        // Config disabled mid-loop: remove memory context and strip memory tools.
        if (!config.enabled() || !config.autoInjectionEnabled()) {
            return rebuildForDisabledConfig(request, memIdx, config);
        }

        // Recheck verifies already-assembled facts by content; it does not
        // inject facts absent at assembly time (budget, config, or empty set)
        // and does not substitute new facts for forgotten ones.
        if (memIdx < 0) {
            return request;
        }

        String existingBody = request.messages().get(memIdx).content();
        List<String> assembledContents =
                DurableUserFactsProvider.parseFactContents(existingBody);
        if (assembledContents.isEmpty()) {
            return rebuildWithoutMemory(request, memIdx);
        }

        List<UserFact> verifiedFacts = memoryService.verifyActiveByContent(
                route.tenantId(), meta.userId(), meta.projectId(),
                assembledContents);

        if (verifiedFacts.isEmpty()) {
            return rebuildWithoutMemory(request, memIdx);
        }

        if (verifiedFacts.size() == assembledContents.size()) {
            return request;
        }

        String newBody = DurableUserFactsProvider.formatFactBlock(verifiedFacts, config);
        return rebuildWithReplacedMemory(request, memIdx, newBody, verifiedFacts.size());
    }

    private ChatCompletionRequest rebuildForDisabledConfig(
            ChatCompletionRequest request, int memIdx, MemoryModuleConfig config) {
        List<MessageEntry> messages = memIdx >= 0
                ? withoutIndex(request.messages(), memIdx)
                : request.messages();
        Map<String, String> aux = memIdx >= 0
                ? updatedAuxiliaryFields(request.auxiliaryFields(), 0)
                : request.auxiliaryFields();
        List<ToolDefinition> tools =
                (!config.enabled() || !config.toolExposureEnabled())
                        && hasMemoryTools(request.tools())
                        ? filterOutMemoryTools(request.tools())
                        : request.tools();
        if (messages == request.messages() && tools == request.tools()) {
            return request;
        }
        return rebuildWithAux(request, messages, tools, aux);
    }

    private static ChatCompletionRequest removeUnverifiedMemory(ChatCompletionRequest request) {
        int memIdx = findMemoryFactsMessageIndex(request.messages());
        if (memIdx < 0) {
            return request;
        }
        return rebuildWithoutMemory(request, memIdx);
    }

    private static boolean containsToolResultMessages(List<MessageEntry> messages) {
        for (MessageEntry msg : messages) {
            if (msg.role() == LlmRole.TOOL) {
                return true;
            }
        }
        return false;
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

    private static String extractLastUserQuery(List<MessageEntry> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER && msg.content() != null
                    && !msg.content().startsWith(
                            DurableUserFactsProvider.FACTS_BOUNDARY_PREFIX)) {
                return msg.content();
            }
        }
        return null;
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
        Map<String, String> aux = original != null
                ? new HashMap<>(original) : new HashMap<>();
        if (factsCount > 0) {
            aux.put(AUX_MEMORY_FACTS_COUNT, String.valueOf(factsCount));
        } else {
            aux.remove(AUX_MEMORY_FACTS_COUNT);
        }
        return aux;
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
            String newContent, int factsCount) {
        List<MessageEntry> messages = new ArrayList<>(src.messages());
        MessageEntry old = messages.get(memoryMessageIndex);
        messages.set(memoryMessageIndex,
                new MessageEntry(old.role(), newContent, null, null));
        Map<String, String> aux = updatedAuxiliaryFields(
                src.auxiliaryFields(), factsCount);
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
}
