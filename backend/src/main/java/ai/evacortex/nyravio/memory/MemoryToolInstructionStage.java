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
import org.springframework.stereotype.Service;

@Service
public class MemoryToolInstructionStage implements PipelineStage {

    private static final String INSTRUCTION_BLOCK = "nyravio.memory_tool_instructions";

    static final int PRIORITY = 11;
    static final Set<String> MEMORY_TOOL_NAMES = Set.of("remember", "forget");

    private final MemoryOperationPolicy operationPolicy;
    private final MemoryModuleConfigResolver configResolver;

    public MemoryToolInstructionStage(MemoryOperationPolicy operationPolicy,
                                      MemoryModuleConfigResolver configResolver) {
        this.operationPolicy = operationPolicy;
        this.configResolver = configResolver;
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
            return removeStaleInstructions(request);
        }
        String conversationId = extractChatId(request);
        MemoryOperationPolicy.PolicyDecision decision =
                operationPolicy.checkAutoExtraction(route.tenantId(), conversationId);
        if (!decision.allowed()) {
            return stripMemoryTools(request);
        }
        return removeStaleInstructions(request);
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                              ProviderRoute route) {
        if (!hasMemoryTools(request.tools())) {
            return removeStaleInstructions(request);
        }

        String conversationId = extractChatId(request);
        MemoryOperationPolicy.PolicyDecision decision =
                operationPolicy.checkAutoExtraction(route.tenantId(), conversationId);
        if (!decision.allowed()) {
            return stripMemoryTools(request);
        }

        MemoryModuleConfig config = configResolver.resolve();
        List<MessageEntry> messages = MessageInsertion.insertAfterLastSystem(
                withoutInstructions(request),
                new MessageEntry(LlmRole.DEVELOPER,
                        config.memoryToolInstruction(), null, null, null, INSTRUCTION_BLOCK, null,
                        MessageEntry.InstructionOrigin.MEMORY));

        return rebuild(request, messages, request.tools());
    }

    private String extractChatId(ChatCompletionRequest request) {
        if (request.auxiliaryFields() == null) {
            return null;
        }
        return request.auxiliaryFields().get("chat_id");
    }

    private ChatCompletionRequest stripMemoryTools(ChatCompletionRequest request) {
        List<ToolDefinition> filtered = request.tools().stream()
                .filter(t -> !MEMORY_TOOL_NAMES.contains(t.name()))
                .toList();
        return removeStaleInstructions(rebuild(request, request.messages(), filtered));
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

    public static ChatCompletionRequest removeStaleInstructions(ChatCompletionRequest request) {
        if (request.messages() == null || (request.tools() != null
                && request.tools().stream().map(ToolDefinition::name).collect(java.util.stream.Collectors.toSet())
                        .containsAll(MEMORY_TOOL_NAMES))) {
            return request;
        }
        var messages = withoutInstructions(request);
        return messages.size() == request.messages().size() ? request : rebuild(request, messages, request.tools());
    }

    private static List<MessageEntry> withoutInstructions(ChatCompletionRequest request) {
        return request.messages().stream()
                .filter(message -> message.origin() != MessageEntry.InstructionOrigin.MEMORY).toList();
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
