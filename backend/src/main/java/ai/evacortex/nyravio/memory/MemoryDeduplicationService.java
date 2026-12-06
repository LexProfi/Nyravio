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

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Implements the normative 6-row deduplication decision contract (spec §3.12).
 *
 * <p>Resolution order:
 * <ol>
 *   <li>Content identity — exact match after normalization → no-op dedup</li>
 *   <li>Explicit supersession — 6 eligibility checks → supersede or reject</li>
 *   <li>Explicit equivalence — 4 eligibility checks → no-op equivalence or reject</li>
 *   <li>Explicit independence — verify all candidates in dispatched context → store or conservative skip</li>
 *   <li>No relation signal with candidates → conservative skip</li>
 *   <li>No candidates → store new</li>
 * </ol>
 */
@Service
public class MemoryDeduplicationService {

    private static final Logger log = LoggerFactory.getLogger(MemoryDeduplicationService.class);

    private final UserFactRepository factRepository;
    private final MemoryModuleConfigResolver configResolver;
    private final MemoryVectorService vectorService;

    public MemoryDeduplicationService(UserFactRepository factRepository,
                                       MemoryModuleConfigResolver configResolver,
                                       MemoryVectorService vectorService) {
        this.factRepository = factRepository;
        this.configResolver = configResolver;
        this.vectorService = vectorService;
    }

    public sealed interface DedupDecision {
        record StoreNew() implements DedupDecision {}
        record NoOpDedup(String existingFactId) implements DedupDecision {}
        record NoOpEquivalence(String existingFactId) implements DedupDecision {}
        record StoreIndependent() implements DedupDecision {}
        record Supersede(String predecessorId) implements DedupDecision {}
        record ConservativeSkip(String reason) implements DedupDecision {}
        record Reject(String reason) implements DedupDecision {}
    }

    /**
     * Evaluates the dedup decision for a candidate fact.
     *
     * @param tenantId          tenant isolation key
     * @param userId            user isolation key
     * @param candidateContent  the new fact content
     * @param candidateCategory the new fact category
     * @param projectId         project scope (nullable for global)
     * @param relation          the model's explicit relation signal (nullable)
     * @param dispatchedFactIds fact IDs+versions dispatched to the model (e.g. "id:version")
     * @return exactly one dedup decision
     */
    public DedupDecision evaluate(String tenantId, String userId,
                                   String candidateContent, String candidateCategory,
                                   String projectId, FactRelation relation,
                                   List<String> dispatchedFactIds) {
        String normalizedContent = candidateContent.strip().toLowerCase(Locale.ROOT);
        String effectiveProjectId = projectId != null && !projectId.isBlank()
                ? projectId : null;

        // Step 1: Content identity check
        Optional<UserFact> exactMatch = findExactMatch(
                tenantId, userId, effectiveProjectId, normalizedContent);
        if (exactMatch.isPresent()) {
            return new DedupDecision.NoOpDedup(exactMatch.get().getId());
        }

        // Find similarity candidates
        List<UserFact> candidates = findSimilarityCandidates(
                tenantId, userId, effectiveProjectId, candidateContent);

        // Step 2-4: Handle explicit relation signal
        if (relation != null) {
            return evaluateWithRelation(
                    tenantId, userId, effectiveProjectId,
                    relation, candidates, dispatchedFactIds);
        }

        // Step 5: No relation signal
        if (!candidates.isEmpty()) {
            return new DedupDecision.ConservativeSkip(
                    "candidates found above similarity threshold without relation signal");
        }

        // Step 6: No candidates
        return new DedupDecision.StoreNew();
    }

    private DedupDecision evaluateWithRelation(
            String tenantId, String userId, String projectId,
            FactRelation relation, List<UserFact> candidates,
            List<String> dispatchedFactIds) {

        return switch (relation.type()) {
            case SUPERSEDES -> evaluateSupersession(
                    tenantId, userId, projectId,
                    relation, dispatchedFactIds);
            case EQUIVALENT -> evaluateEquivalence(
                    tenantId, userId, projectId,
                    relation, dispatchedFactIds);
            case INDEPENDENT -> evaluateIndependence(
                    candidates, dispatchedFactIds);
        };
    }

    /**
     * Supersession eligibility: 6 checks per spec §3.12.
     */
    private DedupDecision evaluateSupersession(
            String tenantId, String userId, String projectId,
            FactRelation relation, List<String> dispatchedFactIds) {

        if (relation.target() == null || relation.target().isBlank()) {
            return new DedupDecision.Reject(
                    "supersession requires a target fact content");
        }

        // Check 1: Predecessor identification — unambiguous match by content
        List<UserFact> matches = findByNormalizedContent(
                tenantId, userId, projectId, relation.target());
        if (matches.isEmpty()) {
            return new DedupDecision.Reject(
                    "supersession target not found");
        }
        if (matches.size() > 1) {
            return new DedupDecision.Reject(
                    "supersession target is ambiguous (matches " + matches.size() + " facts)");
        }

        UserFact predecessor = matches.getFirst();

        // Check 2: Tenant, owner, scope — already enforced by query scope

        // Check 3: Active state
        if (predecessor.isForgotten()) {
            return new DedupDecision.Reject(
                    "supersession target is already forgotten");
        }

        // Check 4: Current authority — model cannot overwrite user-corrected fact
        if ("user".equals(predecessor.getLastModifiedBy())) {
            return new DedupDecision.Reject(
                    "supersession target was corrected by user; model cannot overwrite");
        }

        // Check 5: Revision actuality — the predecessor's version must match
        // what was dispatched
        Set<String> dispatched = parseDispatchedSet(dispatchedFactIds);
        String predecessorRevision = predecessor.getId() + ":" + predecessor.getVersion();
        if (!dispatched.contains(predecessorRevision)) {
            // Check 6: Dispatch verification — was the predecessor in dispatched context?
            if (!dispatched.stream().anyMatch(d -> d.startsWith(predecessor.getId() + ":"))) {
                return new DedupDecision.Reject(
                        "supersession target was not in dispatched context");
            }
            return new DedupDecision.Reject(
                    "supersession target revision does not match dispatched version");
        }

        return new DedupDecision.Supersede(predecessor.getId());
    }

    /**
     * Equivalence eligibility: 4 checks per spec §3.12.
     */
    private DedupDecision evaluateEquivalence(
            String tenantId, String userId, String projectId,
            FactRelation relation, List<String> dispatchedFactIds) {

        if (relation.target() == null || relation.target().isBlank()) {
            return new DedupDecision.Reject(
                    "equivalence requires a target fact content");
        }

        // Check 1: Target identification
        List<UserFact> matches = findByNormalizedContent(
                tenantId, userId, projectId, relation.target());
        if (matches.isEmpty()) {
            return new DedupDecision.Reject(
                    "equivalence target not found");
        }
        if (matches.size() > 1) {
            return new DedupDecision.Reject(
                    "equivalence target is ambiguous (matches " + matches.size() + " facts)");
        }

        UserFact target = matches.getFirst();

        // Check 2: Tenant, owner, scope — enforced by query

        // Check 3: Active state
        if (target.isForgotten()) {
            return new DedupDecision.Reject(
                    "equivalence target is already forgotten");
        }

        // Check 4: Dispatch verification
        Set<String> dispatched = parseDispatchedSet(dispatchedFactIds);
        String targetRevision = target.getId() + ":" + target.getVersion();
        if (!dispatched.contains(targetRevision)) {
            return new DedupDecision.Reject(
                    "equivalence target was not in dispatched context");
        }

        return new DedupDecision.NoOpEquivalence(target.getId());
    }

    /**
     * Independence: verify all candidates were in dispatched context.
     */
    private DedupDecision evaluateIndependence(
            List<UserFact> candidates, List<String> dispatchedFactIds) {

        if (candidates.isEmpty()) {
            return new DedupDecision.StoreIndependent();
        }

        Set<String> dispatchedIds = parseDispatchedIdSet(dispatchedFactIds);
        for (UserFact candidate : candidates) {
            if (!dispatchedIds.contains(candidate.getId())) {
                return new DedupDecision.ConservativeSkip(
                        "candidate '" + candidate.getId()
                                + "' was not in dispatched context; independence unverifiable");
            }
        }

        return new DedupDecision.StoreIndependent();
    }

    private Optional<UserFact> findExactMatch(String tenantId, String userId,
                                               String projectId,
                                               String normalizedContent) {
        if (projectId == null) {
            return factRepository.findActiveGlobalWithContent(
                    tenantId, userId, normalizedContent);
        }
        return factRepository.findActiveProjectWithContent(
                tenantId, userId, projectId, normalizedContent);
    }

    List<UserFact> findSimilarityCandidates(
            String tenantId, String userId, String projectId,
            String candidateContent) {

        double threshold = resolveThreshold(tenantId);
        List<UserFact> activeFacts = loadActiveFacts(tenantId, userId, projectId);

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (vectorService != null && vectorService.isAvailable(tenantId)) {
            try {
                List<String> factIds = activeFacts.stream()
                        .map(UserFact::getId).toList();
                List<MemoryVectorService.ScoredFactId> scored =
                        vectorService.findSimilar(
                                tenantId, factIds, candidateContent,
                                factIds.size());
                if (!scored.isEmpty()) {
                    Set<String> matchingIds = scored.stream()
                            .filter(s -> s.similarity() >= threshold)
                            .map(MemoryVectorService.ScoredFactId::factId)
                            .collect(Collectors.toSet());
                    return activeFacts.stream()
                            .filter(f -> matchingIds.contains(f.getId()))
                            .toList();
                }
            } catch (Exception e) {
                log.debug("Vector similarity failed, falling back to "
                        + "lexical: {}", e.getMessage());
            }
        }

        String[] candidateTokens = tokenize(candidateContent);
        if (candidateTokens.length == 0) {
            return List.of();
        }
        return activeFacts.stream()
                .filter(f -> computeSimilarity(candidateTokens,
                        f.getContent()) >= threshold)
                .toList();
    }

    private List<UserFact> findByNormalizedContent(
            String tenantId, String userId, String projectId, String content) {
        String normalized = content.strip().toLowerCase(Locale.ROOT);
        Optional<UserFact> match;
        if (projectId == null) {
            match = factRepository.findActiveGlobalWithContent(
                    tenantId, userId, normalized);
        } else {
            match = factRepository.findActiveProjectWithContent(
                    tenantId, userId, projectId, normalized);
        }
        return match.map(List::of).orElse(List.of());
    }

    private List<UserFact> loadActiveFacts(String tenantId, String userId,
                                            String projectId) {
        if (projectId == null) {
            return factRepository
                    .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                            tenantId, userId,
                            org.springframework.data.domain.PageRequest.of(0, 2000));
        }
        return factRepository
                .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, projectId,
                        org.springframework.data.domain.PageRequest.of(0, 2000));
    }

    static double computeSimilarity(String[] candidateTokens, String factContent) {
        String[] factTokens = tokenize(factContent);
        if (candidateTokens.length == 0 || factTokens.length == 0) {
            return 0.0;
        }
        Set<String> candidateSet = new HashSet<>(Arrays.asList(candidateTokens));
        Set<String> factSet = new HashSet<>(Arrays.asList(factTokens));
        long intersectionSize = candidateSet.stream()
                .filter(factSet::contains)
                .count();
        long unionSize = candidateSet.size() + factSet.size() - intersectionSize;
        if (unionSize == 0) {
            return 0.0;
        }
        return (double) intersectionSize / unionSize;
    }

    static String[] tokenize(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\s]", " ")
                .split("\\s+");
    }

    private double resolveThreshold(String tenantId) {
        try {
            return configResolver.resolve(tenantId).dedupSimilarityThreshold();
        } catch (Exception e) {
            return 0.92;
        }
    }

    private static Set<String> parseDispatchedSet(List<String> dispatched) {
        if (dispatched == null || dispatched.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(dispatched);
    }

    private static Set<String> parseDispatchedIdSet(List<String> dispatched) {
        if (dispatched == null || dispatched.isEmpty()) {
            return Set.of();
        }
        return dispatched.stream()
                .map(entry -> {
                    int colonIdx = entry.indexOf(':');
                    return colonIdx > 0 ? entry.substring(0, colonIdx) : entry;
                })
                .collect(Collectors.toSet());
    }
}
