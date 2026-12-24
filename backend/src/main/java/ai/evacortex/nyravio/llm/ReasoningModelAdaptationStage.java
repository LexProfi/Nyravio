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
package ai.evacortex.nyravio.llm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class ReasoningModelAdaptationStage implements PipelineStage {

    private static final int PRIORITY = 95;
    private static final List<String> REASONING_PREFIXES =
            List.of("o1", "o3");
    private static final String MAX_COMPLETION_TOKENS_KEY =
            "reasoning.max_completion_tokens";

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ChatCompletionRequest preDispatch(
            ChatCompletionRequest request, ProviderRoute route) {
        // CompletionService has resolved aliases to the provider's model ID.
        // A local registration name is not a wire protocol capability.
        if (!isReasoningModel(request.modelIdentifier())) {
            return request;
        }

        List<MessageEntry> rewrittenMessages =
                rewriteSystemToDeveloper(request.messages());

        Map<String, String> auxiliaryFields =
                buildAuxiliaryFields(request);

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                rewrittenMessages,
                request.streaming(),
                request.samplingParameters(),
                null,
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                auxiliaryFields);
    }

    private boolean isReasoningModel(String modelIdentifier) {
        if (modelIdentifier == null) {
            return false;
        }
        String lower = modelIdentifier.substring(modelIdentifier.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        for (String prefix : REASONING_PREFIXES) {
            if (lower.equals(prefix) || lower.startsWith(prefix + "-") || lower.startsWith(prefix + ":")) {
                return true;
            }
        }
        return false;
    }

    private List<MessageEntry> rewriteSystemToDeveloper(
            List<MessageEntry> messages) {
        if (messages == null) {
            return null;
        }
        List<MessageEntry> result = new ArrayList<>(messages.size());
        for (MessageEntry entry : messages) {
            if (entry.role() == LlmRole.SYSTEM) {
                result.add(entry.withRole(LlmRole.DEVELOPER));
            } else {
                result.add(entry);
            }
        }
        return List.copyOf(result);
    }

    private Map<String, String> buildAuxiliaryFields(
            ChatCompletionRequest request) {
        Map<String, String> fields = request.auxiliaryFields() != null
                ? new HashMap<>(request.auxiliaryFields())
                : new HashMap<>();
        if (request.messages() != null && request.messages().stream().anyMatch(m -> m.role() == LlmRole.SYSTEM)) {
            fields.put(PipelineRequestKeys.ADAPTED_ROLES, "true");
        }
        if (request.maxOutputTokens() != null) {
            fields.put(MAX_COMPLETION_TOKENS_KEY,
                    request.maxOutputTokens().toString());
        }
        return fields.isEmpty() ? null : Map.copyOf(fields);
    }
}
