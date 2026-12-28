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
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolCallIntegrity;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
final class FinalRequestValidationStage implements PipelineStage {
    private final ContextAssembler assembler;

    private final ai.evacortex.nyravio.skill.SkillDisclosure disclosure;

    FinalRequestValidationStage(ContextAssembler assembler, ai.evacortex.nyravio.skill.SkillDisclosure disclosure) {
        this.assembler = assembler;
        this.disclosure = disclosure;
    }

    @Override
    public int priority() {
        return Integer.MAX_VALUE;
    }

    @Override
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        return request;
    }

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
        var reconciled = ai.evacortex.nyravio.memory.MemoryToolInstructionStage.removeStaleInstructions(request);
        var sanitized = assembler.resetHeadroom(sanitize(reconciled, false));
        int budget = assembler.inputBudget(sanitized, route);
        var expanded = disclosure.render(sanitized, route, budget);
        return sanitize(assembler.fitInput(expanded, budget), true);
    }

    private static ChatCompletionRequest sanitize(ChatCompletionRequest request, boolean forProvider) {
        var messages = request.messages() == null ? List.<ai.evacortex.nyravio.llm.MessageEntry>of()
                : ToolCallIntegrity.sanitize(request.messages());
        // Exclusion diagnostics are internal. Only admitted schemas belong on the wire.
        if (!messages.isEmpty()) messages.removeIf(message -> message.origin()
                == ai.evacortex.nyravio.llm.MessageEntry.InstructionOrigin.TOOL_EXCLUSIONS);
        if (messages.isEmpty()) {
            throw new IllegalStateException("Model dispatch contains no valid messages");
        }
        // Match adapters with a separate system field. Do this after fitting so evidence
        // and its guidance are still classified together during budget enforcement.
        if (forProvider) {
            messages.sort(java.util.Comparator.comparing(m ->
                    m.role() != LlmRole.SYSTEM && m.role() != LlmRole.DEVELOPER));
        }
        if (messages.equals(request.messages())) {
            return request;
        }
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), request.tools(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }
}
