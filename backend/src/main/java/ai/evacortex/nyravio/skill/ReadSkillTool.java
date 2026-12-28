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

import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.tool.BuiltInToolHandler;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
final class ReadSkillTool implements BuiltInToolHandler {
    static final String NAME = ai.evacortex.nyravio.llm.WorkspaceHistory.SKILL;
    static final String ACTIVATION = "nyravio.skill.";
    private final SkillRegistry registry;
    private final ObjectMapper mapper;

    ReadSkillTool(SkillRegistry registry, ObjectMapper mapper) {
        this.registry = registry;
        this.mapper = mapper;
    }

    @Override public String toolName() { return NAME; }
    @Override public boolean canRunConcurrently() { return true; }

    @Override public ToolExecutionType executionType() { return ToolExecutionType.RESULT_BACK; }

    @Override
    public ToolDefinition toolDefinition() {
        return new ToolDefinition(NAME, "Load one listed specialty for its format and quality checks. Reuse guidance already supplied."
                + " If unavailable, use the embedded contract. Do not retry.",
                """
                {"type":"object","properties":{"name":{"type":"string","description":"Exact catalog name","minLength":1,"maxLength":64}},
                 "required":["name"],"additionalProperties":false}
                """);
    }

    @Override
    public boolean availableFor(ChatCompletionRequest request, ProviderRoute route) {
        return SkillDisclosure.interactive(request) && route.connection() != null
                && request.supportsTools();
    }

    @Override
    public CompletableFuture<ToolCallResult> execute(AccumulatedToolCall call, ToolDispatchContext context) {
        var scope = new SkillSource.Scope(context.tenantId(), context.userId(),
                context.projectId(), context.conversationId());
        if (context.allowedToolNames() != null && context.allowedToolNames().contains(NAME)
                && call.arguments() != null && call.arguments().length() <= 256) {
            try {
                var args = mapper.readTree(call.arguments());
                String name = args.path("name").asString("");
                if (args.isObject() && args.size() == 1 && args.path("name").isString()
                        && name.length() <= 64 && registry.resolve(scope, name).isPresent()) {
                    // Only a receipt travels in TOOL. Resolve trusted text again at the dispatch boundary.
                    return CompletableFuture.completedFuture(new ToolCallResult.Success(
                            call.toolCallId(), NAME, "Requested " + name + ".",
                            null, null, ACTIVATION + name));
                }
            } catch (tools.jackson.core.JacksonException invalid) {
                // Do not echo untrusted arguments.
            }
        }
        return CompletableFuture.completedFuture(new ToolCallResult.Failure(
                call.toolCallId(), NAME, "Unknown or unavailable skill. Use the embedded contract. Do not retry."));
    }
}
