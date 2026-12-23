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
package ai.evacortex.nyravio.skill;

import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public final class SkillDisclosure implements PipelineStage {
    static final String BLOCK = "nyravio.platform";
    private final SkillRegistry registry;
    private final BuiltInSkills builtIns;

    SkillDisclosure(SkillRegistry registry, BuiltInSkills builtIns) {
        this.registry = registry;
        this.builtIns = builtIns;
    }

    @Override public int priority() { return 13; }
    @Override public StageCategory category() { return StageCategory.REQUIRED; }

    static boolean interactive(ChatCompletionRequest request) {
        return !request.isBackgroundTask() && request.metadata() != null && request.metadata().userId() != null
                && request.auxiliaryFields() != null && request.auxiliaryFields().get("chat_id") != null;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        return interactive(request) ? render(request, route, 0) : request;
    }

    public ChatCompletionRequest render(ChatCompletionRequest request, ProviderRoute route, int budget) {
        if (!interactive(request)) return request;
        var scope = new SkillSource.Scope(route.tenantId(), request.metadata().userId(),
                request.metadata().projectId(), request.auxiliaryFields().get("chat_id"));
        var skills = registry.available(scope).stream().filter(e -> e.trust() == SkillRegistry.Trust.PLATFORM)
                .map(SkillRegistry.Entry::skill).toList();
        var messages = new ArrayList<MessageEntry>();
        var active = new LinkedHashSet<String>();
        for (var message : request.messages()) {
            if (message.role() == LlmRole.SYSTEM && BLOCK.equals(message.name())) continue;
            if (message.role() == LlmRole.TOOL && message.name() != null
                    && message.name().startsWith(ReadSkillTool.ACTIVATION)) {
                active.add(message.name().substring(ReadSkillTool.ACTIVATION.length()));
            }
            messages.add(message);
        }
        boolean discovery = request.tools() != null
                && request.tools().stream().anyMatch(t -> ReadSkillTool.NAME.equals(t.name()));
        StringBuilder instructions = new StringBuilder(builtIns.platform);
        instructions.append("\n\n").append(skills.stream().filter(s -> s.name().equals("artifact-authoring"))
                .findFirst().orElseThrow().compact());
        if (discovery) instructions.append("\n\n").append(builtIns.discovery);
        for (var skill : skills) {
            instructions.append("\n");
            if (discovery) instructions.append(skill.name()).append(" — ");
            instructions.append(skill.description());
        }

        if (budget == 0) return withBlock(request, messages, instructions);
        int room = budget - TokenEstimator.estimate(messages) - TokenEstimator.estimateToolDefinitions(request.tools());
        for (var skill : skills) {
            boolean requested = active.contains(skill.name());
            if (discovery && !requested) continue;
            String details = "\n\n" + skill.instructions();
            if (TokenEstimator.estimateMessage(new MessageEntry(LlmRole.SYSTEM,
                    instructions.toString() + details, null, null)) <= room) {
                instructions.append(details);
            }
        }
        return withBlock(request, messages, instructions);
    }

    private static ChatCompletionRequest withBlock(ChatCompletionRequest request, List<MessageEntry> messages,
                                                    StringBuilder instructions) {
        messages.addFirst(new MessageEntry(LlmRole.SYSTEM, instructions.toString(), null, null, null, BLOCK));
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), request.tools(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }
}
