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
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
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
        List<ToolDefinition> filtered = request.tools().stream()
                .filter(t -> !MEMORY_TOOL_NAMES.contains(t.name()))
                .toList();
        return rebuild(request, request.messages(), filtered);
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

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                      ProviderRoute route) {
        if (!containsToolResultMessages(request.messages())) {
            return request;
        }

        int memIdx = findMemoryFactsMessageIndex(request.messages());

        RequestMetadata meta = request.metadata();
        if (meta == null || meta.userId() == null) {
            return request;
        }

        MemoryModuleConfig config = configResolver.resolve(route.tenantId());

        if (!config.enabled() || !config.autoInjectionEnabled()) {
            return memIdx >= 0 ? rebuildWithoutMessage(request, memIdx) : request;
        }

        String query = extractLastUserQuery(request.messages());
        List<UserFact> currentFacts = memoryService.retrieveForContext(
                route.tenantId(), meta.userId(), meta.projectId(),
                query, config.topK());

        if (currentFacts.isEmpty()) {
            return memIdx >= 0 ? rebuildWithoutMessage(request, memIdx) : request;
        }

        String newBody = DurableUserFactsProvider.formatFactBlock(currentFacts, config);

        if (memIdx >= 0) {
            String existing = request.messages().get(memIdx).content();
            if (newBody.equals(existing)) {
                return request;
            }
            return rebuildWithReplacedMessage(request, memIdx, newBody);
        }

        return request;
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
            String content = messages.get(i).content();
            if (content != null
                    && content.contains(DurableUserFactsProvider.FACTS_BEGIN)) {
                return i;
            }
        }
        return -1;
    }

    private static String extractLastUserQuery(List<MessageEntry> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry msg = messages.get(i);
            if (msg.role() == LlmRole.USER && msg.content() != null
                    && !msg.content().contains(DurableUserFactsProvider.FACTS_BEGIN)) {
                return msg.content();
            }
        }
        return null;
    }

    private static ChatCompletionRequest rebuildWithoutMessage(
            ChatCompletionRequest src, int index) {
        List<MessageEntry> messages = new ArrayList<>(src.messages());
        messages.remove(index);
        return rebuild(src, messages, src.tools());
    }

    private static ChatCompletionRequest rebuildWithReplacedMessage(
            ChatCompletionRequest src, int index, String newContent) {
        List<MessageEntry> messages = new ArrayList<>(src.messages());
        MessageEntry old = messages.get(index);
        messages.set(index, new MessageEntry(old.role(), newContent, null, null));
        return rebuild(src, messages, src.tools());
    }
}
