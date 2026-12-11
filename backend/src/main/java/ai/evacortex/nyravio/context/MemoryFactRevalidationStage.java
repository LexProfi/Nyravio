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
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Revalidates injected memory facts before each model dispatch, including
 * tool continuation dispatches. Removes facts that have been forgotten,
 * version-changed, or whose policy no longer permits auto-recall.
 *
 * <p>When all facts are still valid, the request passes through unchanged.
 * When some facts are invalid, the memory section is rebuilt without them.
 * When all facts are invalid, the memory message is stripped entirely.
 *
 * <p>Priority is set higher (later) than the context engine stage so that
 * revalidation runs after context assembly and budget enforcement.
 */
@Service
public class MemoryFactRevalidationStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryFactRevalidationStage.class);

    static final int PRIORITY = 95;
    static final String FACT_IDS_AUX_KEY = "nyravio.memory_fact_ids";

    private final UserFactRepository factRepository;
    private final MemoryOperationPolicy operationPolicy;

    public MemoryFactRevalidationStage(UserFactRepository factRepository,
                                       MemoryOperationPolicy operationPolicy) {
        this.factRepository = factRepository;
        this.operationPolicy = operationPolicy;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public StageCategory category() {
        return StageCategory.OPTIONAL;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                             ProviderRoute route) {
        return request;
    }

    /**
     * Before each model dispatch (including tool continuations), re-verify
     * the fact IDs recorded during initial assembly. Remove any that are
     * now forgotten, version-changed, or policy-denied. Does not re-search.
     */
    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                     ProviderRoute route) {
        Map<String, String> aux = request.auxiliaryFields();
        if (aux == null) {
            return request;
        }
        String factIdsRaw = aux.get(FACT_IDS_AUX_KEY);
        if (factIdsRaw == null || factIdsRaw.isBlank()) {
            return request;
        }

        // Parse "id1:version1,id2:version2,..."
        Map<String, Integer> expectedVersions = parseFactIds(factIdsRaw);
        if (expectedVersions.isEmpty()) {
            return request;
        }

        // Policy re-check
        String chatId = aux.get("chat_id");
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkAutoRecall(route.tenantId(), chatId);
        if (!policy.allowed()) {
            return stripMemoryMessage(request);
        }

        // Load current fact state from DB
        List<UserFact> currentFacts = factRepository.findAllById(expectedVersions.keySet());
        Set<String> validFactIds = new HashSet<>();

        for (UserFact fact : currentFacts) {
            if (fact.isForgotten()) {
                log.debug("Revalidation: fact {} is now forgotten, stripping", fact.getId());
                continue;
            }
            Integer expectedVersion = expectedVersions.get(fact.getId());
            if (expectedVersion != null && expectedVersion != fact.getVersion()) {
                log.debug("Revalidation: fact {} version changed ({} -> {}), stripping",
                        fact.getId(), expectedVersion, fact.getVersion());
                continue;
            }
            validFactIds.add(fact.getId());
        }

        // Check for missing facts (deleted between assembly and dispatch)
        for (String id : expectedVersions.keySet()) {
            if (!validFactIds.contains(id)
                    && currentFacts.stream().noneMatch(f -> f.getId().equals(id))) {
                log.debug("Revalidation: fact {} no longer exists, stripping", id);
            }
        }

        if (validFactIds.size() == expectedVersions.size()) {
            // All facts still valid — pass through unchanged
            return request;
        }

        if (validFactIds.isEmpty()) {
            return stripMemoryMessage(request);
        }

        // Partial invalidation: rebuild fact IDs in aux
        String newFactIds = validFactIds.stream()
                .map(id -> id + ":" + expectedVersions.get(id))
                .reduce((a, b) -> a + "," + b)
                .orElse("");

        Map<String, String> newAux = new HashMap<>(aux);
        newAux.put(FACT_IDS_AUX_KEY, newFactIds);
        newAux.put("nyravio.memory_facts_count", String.valueOf(validFactIds.size()));

        // Strip the memory message and let the reduced fact set stand
        // (the memory section content is immutable after assembly — we
        // strip the entire block when any fact is invalidated to avoid
        // sending stale data to the model)
        return stripMemoryMessageWithAux(request, newAux);
    }

    private ChatCompletionRequest stripMemoryMessage(ChatCompletionRequest request) {
        Map<String, String> newAux = request.auxiliaryFields() != null
                ? new HashMap<>(request.auxiliaryFields()) : new HashMap<>();
        newAux.remove(FACT_IDS_AUX_KEY);
        newAux.remove("nyravio.memory_facts_count");
        return stripMemoryMessageWithAux(request, newAux);
    }

    private ChatCompletionRequest stripMemoryMessageWithAux(
            ChatCompletionRequest request, Map<String, String> aux) {
        List<MessageEntry> filtered = new ArrayList<>();
        for (MessageEntry msg : request.messages()) {
            if (msg.role() == LlmRole.USER
                    && msg.content() != null
                    && msg.content().contains(DurableUserFactsProvider.FACTS_BEGIN)) {
                continue;
            }
            filtered.add(msg);
        }
        return new ChatCompletionRequest(
                request.modelIdentifier(),
                List.copyOf(filtered),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                Map.copyOf(aux));
    }

    static Map<String, Integer> parseFactIds(String raw) {
        Map<String, Integer> result = new HashMap<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String entry : raw.split(",")) {
            String[] parts = entry.split(":", 2);
            if (parts.length == 2) {
                try {
                    result.put(parts[0], Integer.parseInt(parts[1]));
                } catch (NumberFormatException e) {
                    result.put(parts[0], -1);
                }
            }
        }
        return result;
    }
}
