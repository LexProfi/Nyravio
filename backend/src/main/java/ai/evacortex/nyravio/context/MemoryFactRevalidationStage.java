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
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.memory.MemoryModuleConfig;
import ai.evacortex.nyravio.memory.MemoryConflictResolver;
import ai.evacortex.nyravio.memory.MemoryOperationPolicy;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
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
 * tool continuation dispatches. Verifies tenant isolation, project
 * authorization, policy, active state and version for every fact.
 *
 * <p>When all facts are still valid, the request passes through unchanged.
 * When some facts are invalid, the memory block is rebuilt from the
 * remaining valid facts. When all facts are invalid, the memory message
 * is stripped entirely.
 *
 * <p>Monotonic exclusion: once a fact is excluded in a tool loop, it
 * stays excluded for all subsequent dispatches in that execution.
 *
 * <p>Runs as REQUIRED (fail-closed) after the context engine budget
 * enforcement stage.
 */
@Service
public class MemoryFactRevalidationStage implements PipelineStage {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryFactRevalidationStage.class);

    static final int PRIORITY = 95;
    static final String FACT_IDS_AUX_KEY = ai.evacortex.nyravio.llm.ToolDispatchContext.DispatchedFacts.IDS;
    static final String EXCLUDED_FACT_IDS_AUX_KEY = "nyravio.memory_excluded_fact_ids";
    static final String MEMORY_COUNT_AUX_KEY = "nyravio.memory_facts_count";

    private final UserFactRepository factRepository;
    private final MemoryOperationPolicy operationPolicy;
    private final ProjectAccessPolicy projectAccessPolicy;

    public MemoryFactRevalidationStage(UserFactRepository factRepository,
                                       MemoryOperationPolicy operationPolicy,
                                       ProjectAccessPolicy projectAccessPolicy) {
        this.factRepository = factRepository;
        this.operationPolicy = operationPolicy;
        this.projectAccessPolicy = projectAccessPolicy;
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
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                             ProviderRoute route) {
        return request;
    }

    /**
     * Before each model dispatch (including tool continuations), re-verify
     * the fact IDs recorded during initial assembly. Checks tenant isolation,
     * project authorization, forgotten state, version, and policy.
     * Applies monotonic exclusion across tool continuations.
     */
    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                     ProviderRoute route) {
        Map<String, String> aux = request.auxiliaryFields();
        if (aux == null) {
            return request;
        }

        String factIdsRaw = aux.get(FACT_IDS_AUX_KEY);

        // If no fact IDs tracked, check if stale aux needs cleanup
        if (factIdsRaw == null || factIdsRaw.isBlank()) {
            if (aux.containsKey(MEMORY_COUNT_AUX_KEY)) {
                return replaceAux(request, cleanMemoryAux(aux));
            }
            return request;
        }

        // Structural detection: verify memory message still exists
        // (may have been stripped by budget enforcement)
        int memoryIdx = findMemoryMessageIndex(request.messages());
        if (memoryIdx < 0) {
            return replaceAux(request, clearMemoryAux(aux));
        }

        Map<String, Integer> expectedVersions = parseFactIds(factIdsRaw);
        if (expectedVersions.isEmpty()) {
            return stripMemoryMessage(request, memoryIdx, Set.of());
        }

        // Policy re-check
        String chatId = aux.get("chat_id");
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkAutoRecall(route.tenantId(), chatId);
        if (!policy.allowed()) {
            return stripMemoryMessage(request, memoryIdx,
                    parseExcludedIds(aux.get(EXCLUDED_FACT_IDS_AUX_KEY)));
        }

        // Monotonic exclusion: load previously excluded fact IDs
        Set<String> excluded = parseExcludedIds(aux.get(EXCLUDED_FACT_IDS_AUX_KEY));

        // Authoritative identity from the request — fail-closed if absent
        RequestMetadata meta = request.metadata();
        String requestUserId = meta != null ? meta.userId() : null;
        if (requestUserId == null || requestUserId.isBlank()) {
            log.warn("Revalidation: no authoritative user identity — stripping memory");
            return stripMemoryMessage(request, memoryIdx, excluded);
        }

        // Load current fact state from DB
        List<UserFact> currentFacts = factRepository.findAllById(expectedVersions.keySet());
        Map<String, UserFact> factById = new HashMap<>();
        for (UserFact fact : currentFacts) {
            factById.put(fact.getId(), fact);
        }

        List<UserFact> validFacts = new ArrayList<>();
        // Only the request project can qualify. Recheck once on every dispatch.
        String requestProjectId = meta.projectId();
        boolean projectAllowed = requestProjectId != null
                && currentFacts.stream().anyMatch(f -> requestProjectId.equals(f.getProjectId()))
                && projectAccessPolicy.canAccess(route.tenantId(), requestUserId, requestProjectId);
        Set<String> newlyExcluded = new HashSet<>();

        for (Map.Entry<String, Integer> entry : expectedVersions.entrySet()) {
            String factId = entry.getKey();
            int expectedVersion = entry.getValue();

            // Monotonic exclusion: previously excluded facts cannot return
            if (excluded.contains(factId)) {
                newlyExcluded.add(factId);
                continue;
            }

            UserFact fact = factById.get(factId);
            if (fact == null) {
                log.debug("Revalidation: fact {} no longer exists", factId);
                newlyExcluded.add(factId);
                continue;
            }

            // Tenant isolation check against authoritative route identity
            if (!fact.getTenantId().equals(route.tenantId())) {
                log.warn("Revalidation: fact {} tenant mismatch ({} vs {})",
                        factId, fact.getTenantId(), route.tenantId());
                newlyExcluded.add(factId);
                continue;
            }

            // User identity check: fact must belong to the requesting user
            if (requestUserId != null && !requestUserId.equals(fact.getUserId())) {
                log.warn("Revalidation: fact {} user mismatch ({} vs {})",
                        factId, fact.getUserId(), requestUserId);
                newlyExcluded.add(factId);
                continue;
            }

            if (fact.isForgotten()) {
                log.debug("Revalidation: fact {} is now forgotten", factId);
                newlyExcluded.add(factId);
                continue;
            }

            if (expectedVersion != fact.getVersion()) {
                log.debug("Revalidation: fact {} version changed ({} -> {})",
                        factId, expectedVersion, fact.getVersion());
                newlyExcluded.add(factId);
                continue;
            }

            // Project scope: project-scoped facts must match the current
            // request's project context and pass authorization
            if (fact.getProjectId() != null) {
                if (requestProjectId == null
                        || !fact.getProjectId().equals(requestProjectId)) {
                    log.debug("Revalidation: fact {} project scope mismatch "
                            + "(fact={}, request={})",
                            factId, fact.getProjectId(), requestProjectId);
                    newlyExcluded.add(factId);
                    continue;
                }
                if (!projectAllowed) {
                    log.debug("Revalidation: fact {} project access revoked", factId);
                    newlyExcluded.add(factId);
                    continue;
                }
            }

            if (fact.isPersistentPreference()
                    && ai.evacortex.nyravio.preferences.UserPreferencesPipelineStage
                        .includesCustomInstruction(request.messages(), fact.getContent())) {
                newlyExcluded.add(factId);
                continue;
            }
            validFacts.add(fact);
        }

        var winners = MemoryConflictResolver.currentValues(factRepository, route.tenantId(),
                requestUserId, requestProjectId, validFacts);
        if (winners.size() != validFacts.size()) {
            var retained = winners.stream().map(UserFact::getId).collect(java.util.stream.Collectors.toSet());
            for (var fact : validFacts) {
                if (!retained.contains(fact.getId())) newlyExcluded.add(fact.getId());
            }
            validFacts = winners;
        }

        // Update excluded set (monotonic: union of previous + newly excluded)
        excluded.addAll(newlyExcluded);

        if (validFacts.size() == expectedVersions.size() && newlyExcluded.isEmpty()) {
            // All facts still valid, no changes needed
            return request;
        }

        if (validFacts.isEmpty()) {
            return stripMemoryMessage(request, memoryIdx, excluded);
        }

        return rebuildMemoryBlock(request, memoryIdx, validFacts, excluded,
                policy.configOr(operationPolicy::resolveConfig));
    }

    /**
     * Finds the memory message by server-assigned structural name.
     * Only messages with the canonical name are recognized — client
     * messages cannot set this identity.
     */
    private static int findMemoryMessageIndex(List<MessageEntry> messages) {
        for (int i = 0; i < messages.size(); i++) {
            if (DurableUserFactsProvider.MEMORY_BLOCK_NAME.equals(
                    messages.get(i).name())) {
                return i;
            }
        }
        return -1;
    }

    private ChatCompletionRequest rebuildMemoryBlock(
            ChatCompletionRequest request, int memoryIdx,
            List<UserFact> validFacts, Set<String> excluded, MemoryModuleConfig config) {
        String newContent = DurableUserFactsProvider.formatFactBlock(validFacts, config);
        // The structural name is always server-assigned
        String name = DurableUserFactsProvider.MEMORY_BLOCK_NAME;
        MessageEntry newMessage = new MessageEntry(
                LlmRole.USER, newContent, null, null, null, name);

        List<MessageEntry> messages = new ArrayList<>(request.messages());
        messages.set(memoryIdx, newMessage);

        // Synchronize aux fields with actually-dispatched state
        String newFactIds = validFacts.stream()
                .map(f -> f.getId() + ":" + f.getVersion())
                .reduce((a, b) -> a + "," + b)
                .orElse("");

        Map<String, String> newAux = new HashMap<>(request.auxiliaryFields());
        newAux.put(FACT_IDS_AUX_KEY, newFactIds);
        newAux.put(MEMORY_COUNT_AUX_KEY, String.valueOf(validFacts.size()));
        if (!excluded.isEmpty()) {
            newAux.put(EXCLUDED_FACT_IDS_AUX_KEY, String.join(",", excluded));
        }

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                List.copyOf(messages),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                Map.copyOf(newAux));
    }

    private ChatCompletionRequest stripMemoryMessage(
            ChatCompletionRequest request, int memoryIdx,
            Set<String> excluded) {
        List<MessageEntry> messages = new ArrayList<>(request.messages());
        messages.remove(memoryIdx);

        Map<String, String> newAux = request.auxiliaryFields() != null
                ? new HashMap<>(request.auxiliaryFields()) : new HashMap<>();
        newAux.remove(FACT_IDS_AUX_KEY);
        newAux.remove(MEMORY_COUNT_AUX_KEY);
        if (!excluded.isEmpty()) {
            newAux.put(EXCLUDED_FACT_IDS_AUX_KEY, String.join(",", excluded));
        } else {
            newAux.remove(EXCLUDED_FACT_IDS_AUX_KEY);
        }

        return new ChatCompletionRequest(
                request.modelIdentifier(),
                List.copyOf(messages),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                Map.copyOf(newAux));
    }

    /**
     * Clears memory-related aux fields. Preserves excluded IDs
     * for monotonic exclusion across tool continuations.
     */
    private Map<String, String> clearMemoryAux(Map<String, String> aux) {
        Map<String, String> cleaned = new HashMap<>(aux);
        cleaned.remove(FACT_IDS_AUX_KEY);
        cleaned.remove(MEMORY_COUNT_AUX_KEY);
        return cleaned;
    }

    private Map<String, String> cleanMemoryAux(Map<String, String> aux) {
        Map<String, String> cleaned = new HashMap<>(aux);
        cleaned.remove(MEMORY_COUNT_AUX_KEY);
        return cleaned;
    }

    private ChatCompletionRequest replaceAux(ChatCompletionRequest request,
                                              Map<String, String> newAux) {
        return new ChatCompletionRequest(
                request.modelIdentifier(),
                request.messages(),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                request.routingHints(),
                request.metadata(),
                Map.copyOf(newAux));
    }

    static Set<String> parseExcludedIds(String raw) {
        Set<String> result = new HashSet<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String id : raw.split(",")) {
            String trimmed = id.strip();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    static Map<String, Integer> parseFactIds(String raw) {
        return ai.evacortex.nyravio.llm.ToolDispatchContext.DispatchedFacts.parseFactIds(raw);
    }
}
