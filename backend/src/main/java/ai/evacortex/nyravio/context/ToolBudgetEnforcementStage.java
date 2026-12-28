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
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ToolBudgetEnforcementStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(
                    ToolBudgetEnforcementStage.class);

    static final int PRIORITY = 12;
    static final String EXCLUDED_TOOLS_PREFIX =
            "The following tools are unavailable for this request"
                    + " due to context budget constraints: ";

    private final ContextEngineProperties properties;

    public ToolBudgetEnforcementStage(
            ContextEngineProperties properties) {
        this.properties = properties;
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
        return preDispatch(request, route);
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {

        List<ToolDefinition> tools = request.tools();
        if (tools == null || tools.isEmpty()) {
            return request;
        }

        int budget = properties.toolDescriptionBudget();
        ToolBudgetEnforcer.EnforcementResult result =
                ToolBudgetEnforcer.enforce(tools, budget, request.auxiliaryFields() != null
                        && "true".equals(request.auxiliaryFields().get(
                                ai.evacortex.nyravio.llm.PipelineRequestKeys.CONVERSATION_HIT)));

        if (result.excludedToolNames().isEmpty()) {
            return request;
        }

        log.info("Tool budget enforcement: {} tools excluded"
                        + " (budget={}, total tools={})",
                result.excludedToolNames().size(),
                budget, tools.size());

        List<MessageEntry> messages = injectExclusionNote(
                request.messages(), result.excludedToolNames());

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                messages,
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                result.includedTools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                request.auxiliaryFields());
    }

    List<MessageEntry> injectExclusionNote(
            List<MessageEntry> messages,
            List<String> excludedNames) {

        List<String> sanitized = excludedNames.stream()
                .map(n -> n.replaceAll("[^a-zA-Z0-9_\\-./]", "_"))
                .toList();
        String note = EXCLUDED_TOOLS_PREFIX
                + String.join(", ", sanitized) + ".";
        MessageEntry noteMessage = new MessageEntry(
                LlmRole.DEVELOPER, note, null, null, null, null, null,
                MessageEntry.InstructionOrigin.TOOL_EXCLUSIONS);

        List<MessageEntry> result = new ArrayList<>();
        boolean injected = false;

        for (MessageEntry msg : messages) {
            result.add(msg);
            if (!injected
                    && (msg.role() == LlmRole.SYSTEM
                    || msg.role() == LlmRole.DEVELOPER)) {
                boolean nextIsNonSystem =
                        result.size() < messages.size()
                                && messages.get(result.size()).role()
                                != LlmRole.SYSTEM
                                && messages.get(result.size()).role()
                                != LlmRole.DEVELOPER;
                boolean isLast =
                        result.size() == messages.size();
                if (nextIsNonSystem || isLast) {
                    result.add(noteMessage);
                    injected = true;
                }
            }
        }

        if (!injected) {
            result.addFirst(noteMessage);
        }

        return List.copyOf(result);
    }
}
