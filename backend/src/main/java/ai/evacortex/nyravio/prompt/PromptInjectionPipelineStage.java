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
package ai.evacortex.nyravio.prompt;

import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.MessageInsertion;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import org.springframework.stereotype.Component;

@Component
public class PromptInjectionPipelineStage implements PipelineStage {

    static final String AUX_KEY = "prompt_system_component";
    static final int PRIORITY = 25;

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                              ProviderRoute route) {
        if (request.auxiliaryFields() == null) {
            return request;
        }

        String systemComponent = request.auxiliaryFields().get(AUX_KEY);
        if (systemComponent == null || systemComponent.isBlank()) {
            return request;
        }

        MessageEntry injected = new MessageEntry(LlmRole.SYSTEM, systemComponent, null, null);

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                MessageInsertion.insertAfterLastSystem(request.messages(), injected),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                request.auxiliaryFields());
    }
}
