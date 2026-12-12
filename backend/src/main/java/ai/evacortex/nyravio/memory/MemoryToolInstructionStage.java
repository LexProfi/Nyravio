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
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.MessageInsertion;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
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

    public MemoryToolInstructionStage(MemoryModuleConfigResolver configResolver,
                                      ThreadRepository threadRepository) {
        this.configResolver = configResolver;
        this.threadRepository = threadRepository;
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
    public ChatCompletionRequest beforeModelDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        if (!hasMemoryTools(request.tools())) {
            return request;
        }
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled() || !config.toolExposureEnabled()) {
            return stripMemoryTools(request);
        }
        if (isMemoryExtractionDisabledForThread(request, route.tenantId())) {
            return stripMemoryTools(request);
        }
        return request;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                              ProviderRoute route) {
        if (!hasMemoryTools(request.tools())) {
            return request;
        }

        MemoryModuleConfig config = configResolver.resolve();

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
            log.warn("Failed to check memory extraction for thread={}: [{}]",
                    chatId, e.getClass().getSimpleName());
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
}
