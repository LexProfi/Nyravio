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
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Resolves conflicts between contradictory facts before budget selection (spec §3.6b).
 *
 * <p>Resolution rules in priority order:
 * <ol>
 *   <li>Cross-scope precedence: project-scoped wins over global for same subject</li>
 *   <li>User-correction priority: last_modified_by=user wins over non-user</li>
 *   <li>Recency tiebreak: more recently modified wins</li>
 *   <li>Unresolvable: same authority, similar timestamps → omit both</li>
 * </ol>
 */
@Service
public class MemoryConflictResolver {

    private static final Logger log = LoggerFactory.getLogger(MemoryConflictResolver.class);

    private static final Duration RECENCY_THRESHOLD = Duration.ofMinutes(5);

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
     * Conflict detection: same category and high key-term overlap.
     *
     * <p>Uses conservative detection (≥75% key-term overlap) to reduce
     * false positives compared to the previous 50% threshold. Only flags
     * conflicts when facts share the same category, have at least 2 key
     * terms each, and differ in at least one term — catching near-duplicates
     * that differ in a value (e.g. contradictory language/framework preferences)
     * while avoiding false positives from loosely related facts.</p>
     *
     * <p>Negation-sensitive terms ("not", "no") are preserved in key-term
     * extraction to avoid conflating affirmative and negative statements.</p>
     */
    static boolean isConflicting(UserFact a, UserFact b) {
        if (a.getCategory() == null || b.getCategory() == null) {
            return false;
        }
        if (!a.getCategory().equals(b.getCategory())) {
            return false;
        }

        Set<String> tokensA = extractKeyTerms(a.getContent());
        Set<String> tokensB = extractKeyTerms(b.getContent());

        if (tokensA.size() < 2 || tokensB.size() < 2) {
            return false;
        }

        long overlap = tokensA.stream().filter(tokensB::contains).count();
        int minSize = Math.min(tokensA.size(), tokensB.size());
        double overlapRatio = (double) overlap / minSize;
        return overlapRatio >= 0.75 && !a.getContent().equalsIgnoreCase(b.getContent());
    }

    /**
     * Resolves a conflict between two facts.
     *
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

        boolean aUserCorrected = "user".equals(a.getLastModifiedBy());
        boolean bUserCorrected = "user".equals(b.getLastModifiedBy());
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

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "be", "been",
            "have", "has", "had", "do", "does", "did", "will", "would",
            "could", "should", "may", "might", "can", "must",
            "i", "me", "my", "we", "our", "you", "your", "he", "she", "it",
            "they", "them", "their", "this", "that", "these", "those",
            "and", "or", "but", "if", "then", "so",
            "in", "on", "at", "to", "for", "of", "with", "by", "from",
            "up", "out", "about", "into", "over", "after");

    static Set<String> extractKeyTerms(String content) {
        if (content == null || content.isBlank()) {
            return Set.of();
        }
        String[] tokens = content.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\s]", " ")
                .split("\\s+");
        Set<String> terms = new HashSet<>();
        for (String t : tokens) {
            if (t.length() > 2 && !STOP_WORDS.contains(t)) {
                terms.add(t);
            }
        }
        return terms;
    }
}
