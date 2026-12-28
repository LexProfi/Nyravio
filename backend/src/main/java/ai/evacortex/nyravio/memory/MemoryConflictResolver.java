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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Resolves conflicts between contradictory facts before budget selection.
 *
 * <p>Only a user-supplied single-value key authorizes comparing different
 * values. A category, inferred similarity or shared words cannot establish
 * that two statements are mutually exclusive.</p>
 *
 * <p>Resolution rules when a structural conflict is detected:
 * <ol>
 *   <li>Cross-scope precedence: project-scoped wins over global</li>
 *   <li>User-correction priority: last_modified_by=USER wins</li>
 *   <li>Recency tiebreak: more recently modified wins</li>
 *   <li>Unresolvable: same authority, similar timestamps — omit both</li>
 * </ol>
 */
@Service
public class MemoryConflictResolver {

    private static final Logger log = LoggerFactory.getLogger(MemoryConflictResolver.class);

    /**
     * Check even contenders absent from the scored shortlist. An unscored
     * winner can suppress an obsolete result but cannot enter the prompt.
     */
    public static List<UserFact> currentValues(UserFactRepository repository, String tenant,
                                                String owner, String project, List<UserFact> candidates) {
        var keys = candidates.stream().map(UserFact::getSingleValueKey)
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) return candidates;
        var winners = new java.util.HashMap<String, Integer>();
        for (var winner : uniqueCandidates(repository.findContenders(tenant, owner, project, keys), project)) {
            winners.put(winner.getId(), winner.getVersion());
        }
        return candidates.stream().filter(f -> f.getSingleValueKey() == null
                || Integer.valueOf(f.getVersion()).equals(winners.get(f.getId()))).toList();
    }

    private record Identity(String key, String content) {}

    /** Collapse only identical evidence before top-K selection, preserving scope precedence. */
    static List<UserFact> uniqueCandidates(List<UserFact> facts, String projectId) {
        var unique = new LinkedHashMap<Identity, UserFact>();
        for (var fact : facts) {
            unique.merge(new Identity(fact.getSingleValueKey(), normalize(fact.getContent())), fact, (a, b) -> {
                if (projectId != null && isConflicting(a, b)) return a.getId().equals(resolveConflict(a, b)) ? b : a;
                boolean aUser = a.getLastModifiedBy() == ActorType.USER;
                boolean bUser = b.getLastModifiedBy() == ActorType.USER;
                if (aUser != bUser) return aUser ? a : b;
                return a.getId().compareTo(b.getId()) <= 0 ? a : b;
            });
        }
        // Compare all members with the strongest assertion. If another member
        // has equal authority within the ambiguity interval, omit the whole key.
        var groups = new LinkedHashMap<String, List<UserFact>>();
        for (var fact : unique.values()) {
            if (fact.getSingleValueKey() != null) {
                groups.computeIfAbsent(fact.getSingleValueKey(), ignored -> new ArrayList<>()).add(fact);
            }
        }
        if (groups.isEmpty()) return List.copyOf(unique.values());
        var excluded = new HashSet<String>();
        for (var group : groups.values()) {
            if (group.size() < 2) continue;
            group.sort(java.util.Comparator.comparing((UserFact f) -> f.getProjectId() != null)
                    .thenComparing(f -> f.getLastModifiedBy() == ActorType.USER)
                    .thenComparing(f -> f.getUpdatedAt() == null ? f.getCreatedAt() : f.getUpdatedAt(),
                            java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())).reversed());
            int start = resolveConflict(group.getFirst(), group.get(1)) == null ? 0 : 1;
            for (int i = start; i < group.size(); i++) excluded.add(group.get(i).getId());
        }
        return unique.values().stream().filter(f -> !excluded.contains(f.getId())).toList();
    }

    static final Duration RECENCY_THRESHOLD = Duration.ofMinutes(5);

    /**
     * Filters a list of scored facts, suppressing one side of each detected conflict.
     *
     * @param facts ordered list of facts (by relevance score, descending)
     * @return filtered list with conflicts resolved
     */
    public List<UserFact> resolve(List<UserFact> facts) {
        if (facts == null || facts.size() < 2) {
            return facts != null ? facts : List.of();
        }

        Set<String> suppressed = new HashSet<>();

        for (int i = 0; i < facts.size(); i++) {
            if (suppressed.contains(facts.get(i).getId())) {
                continue;
            }
            for (int j = i + 1; j < facts.size(); j++) {
                if (suppressed.contains(facts.get(j).getId())) {
                    continue;
                }
                UserFact a = facts.get(i);
                UserFact b = facts.get(j);

                if (!isConflicting(a, b)) {
                    continue;
                }

                String loser = resolveConflict(a, b);
                if (loser != null) {
                    suppressed.add(loser);
                } else {
                    suppressed.add(a.getId());
                    suppressed.add(b.getId());
                    log.debug("Unresolvable conflict between {} and {}; omitting both",
                            a.getId(), b.getId());
                }
            }
        }

        if (suppressed.isEmpty()) {
            return facts;
        }

        List<UserFact> result = new ArrayList<>(facts.size() - suppressed.size());
        for (UserFact f : facts) {
            if (!suppressed.contains(f.getId())) {
                result.add(f);
            }
        }
        return result;
    }

    /**
     * Two facts are conflicting when they have near-identical normalized
     * content AND differ in scope (one project-scoped, one global).
     */
    static boolean isConflicting(UserFact a, UserFact b) {
        if (!java.util.Objects.equals(a.getSingleValueKey(), b.getSingleValueKey())) return false;
        String normalizedA = normalize(a.getContent());
        String normalizedB = normalize(b.getContent());
        if (normalizedA.isEmpty() || normalizedB.isEmpty()) {
            return false;
        }
        if (!normalizedA.equals(normalizedB)) {
            return false;
        }
        boolean aProjectScoped = a.getProjectId() != null && !a.getProjectId().isBlank();
        boolean bProjectScoped = b.getProjectId() != null && !b.getProjectId().isBlank();
        return aProjectScoped != bProjectScoped;
    }

    /**
     * @return ID of the fact to suppress, or null if unresolvable
     */
    static String resolveConflict(UserFact a, UserFact b) {
        boolean aProjectScoped = a.getProjectId() != null && !a.getProjectId().isBlank();
        boolean bProjectScoped = b.getProjectId() != null && !b.getProjectId().isBlank();
        if (aProjectScoped && !bProjectScoped) {
            return b.getId();
        }
        if (bProjectScoped && !aProjectScoped) {
            return a.getId();
        }

        boolean aUserCorrected = a.getLastModifiedBy() == ActorType.USER;
        boolean bUserCorrected = b.getLastModifiedBy() == ActorType.USER;
        if (aUserCorrected && !bUserCorrected) {
            return b.getId();
        }
        if (bUserCorrected && !aUserCorrected) {
            return a.getId();
        }

        Instant aTime = a.getUpdatedAt() != null ? a.getUpdatedAt() : a.getCreatedAt();
        Instant bTime = b.getUpdatedAt() != null ? b.getUpdatedAt() : b.getCreatedAt();
        if (aTime != null && bTime != null) {
            Duration diff = Duration.between(aTime, bTime).abs();
            if (diff.compareTo(RECENCY_THRESHOLD) > 0) {
                return aTime.isBefore(bTime) ? a.getId() : b.getId();
            }
        }

        return null;
    }

    static String normalize(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        return java.text.Normalizer.normalize(content.strip(), java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }
}
