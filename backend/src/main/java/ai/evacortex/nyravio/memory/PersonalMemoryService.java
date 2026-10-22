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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalMemoryService {

    static final int MAX_FACTS_PER_USER = 500;
    static final int MAX_CONTENT_LENGTH = 2000;
    static final int MAX_TAGS_PER_FACT = 10;
    static final int MAX_UNIQUE_TAGS_PER_USER = 100;
    static final int MAX_IMPORT_SIZE = 1000;
    public static final int DEFAULT_TOP_K = 10;

    static final Set<String> KNOWN_CATEGORIES = Set.of(
            "identity",
            "profession",
            "project",
            "preference",
            "relationship",
            "location",
            "technical_skill",
            "communication_style",
            "uncategorized",
            "general"
    );

    private final UserFactRepository repository;
    private final AuditService auditService;

    public PersonalMemoryService(UserFactRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    @Transactional
    public UserFact storeFact(String tenantId, String userId, String content,
                              String category, String conversationId,
                              String projectId, Double confidence) {
        if (content == null || content.isBlank()) {
            return null;
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return null;
        }

        String normalizedCategory = normalizeCategory(category);

        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        if (activeCount >= MAX_FACTS_PER_USER) {
            return null;
        }

        UserFact fact = new UserFact(
                tenantId, userId, content, normalizedCategory,
                conversationId, projectId, confidence);
        if (conversationId == null) {
            fact.setSource("manual");
        }
        repository.save(fact);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_STORED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return fact;
    }

    @Transactional
    public int forgetByDescription(String tenantId, String userId,
                                   String projectId, String description) {
        if (description == null || description.isBlank()) {
            return 0;
        }

        List<UserFact> activeFacts = loadVisibleFacts(tenantId, userId, projectId);

        String[] rawKeywords = description.toLowerCase(Locale.ROOT).split("\\s+");
        List<String> keywords = new ArrayList<>();
        for (String kw : rawKeywords) {
            if (!kw.isEmpty()) {
                keywords.add(kw);
            }
        }
        if (keywords.isEmpty()) {
            return 0;
        }

        List<UserFact> matches = new ArrayList<>();
        for (UserFact fact : activeFacts) {
            String lower = fact.getContent().toLowerCase(Locale.ROOT);
            boolean allMatch = true;
            for (String keyword : keywords) {
                if (!lower.contains(keyword)) {
                    allMatch = false;
                    break;
                }
            }
            if (allMatch) {
                matches.add(fact);
            }
        }

        if (matches.isEmpty()) {
            return 0;
        }

        Instant now = Instant.now();
        for (UserFact fact : matches) {
            fact.setForgotten(true);
            fact.setForgottenAt(now);
        }
        repository.saveAll(matches);

        for (UserFact fact : matches) {
            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_FORGOTTEN, AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        }

        return matches.size();
    }

    @Transactional
    public boolean forgetById(String tenantId, String userId, String factId) {
        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return false;
        }

        UserFact fact = found.get();
        fact.setForgotten(true);
        fact.setForgottenAt(Instant.now());
        repository.save(fact);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_FORGOTTEN, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return true;
    }

    @Transactional(readOnly = true)
    public List<UserFact> retrieveForContext(String tenantId, String userId,
                                             String projectId, String query, int topK) {
        List<UserFact> activeFacts = loadVisibleFacts(tenantId, userId, projectId);

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        String[] keywords = query.toLowerCase(Locale.ROOT).split("\\s+");

        record ScoredFact(UserFact fact, int score) {}
        List<ScoredFact> scored = new ArrayList<>(activeFacts.size());

        for (UserFact fact : activeFacts) {
            String lower = fact.getContent().toLowerCase(Locale.ROOT);
            int score = 0;
            for (String keyword : keywords) {
                if (!keyword.isEmpty() && lower.contains(keyword)) {
                    score++;
                }
            }
            scored.add(new ScoredFact(fact, score));
        }

        scored.removeIf(sf -> sf.score() == 0);

        if (scored.isEmpty()) {
            return List.of();
        }

        scored.sort((a, b) -> {
            if (a.score() != b.score()) {
                return Integer.compare(b.score(), a.score());
            }
            return b.fact().getCreatedAt().compareTo(a.fact().getCreatedAt());
        });

        int limit = Math.min(topK, scored.size());
        List<UserFact> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            result.add(scored.get(i).fact());
        }
        return result;
    }

    @Transactional(readOnly = true)
    public long countActiveFacts(String tenantId, String userId) {
        return repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
    }

    @Transactional(readOnly = true)
    public Page<UserFact> listFacts(String tenantId, String userId,
                                     String search, String category, Pageable pageable) {
        boolean hasSearch = search != null && !search.isBlank();
        boolean hasCategory = category != null && !category.isBlank();

        if (hasSearch && hasCategory) {
            return repository.searchByContentAndCategory(
                    tenantId, userId, search.strip(), category, pageable);
        }
        if (hasSearch) {
            return repository.searchByContent(tenantId, userId, search.strip(), pageable);
        }
        if (hasCategory) {
            return repository.findAllByTenantIdAndUserIdAndCategoryAndForgottenFalse(
                    tenantId, userId, category, pageable);
        }
        return repository.findAllByTenantIdAndUserIdAndForgottenFalse(
                tenantId, userId, pageable);
    }

    @Transactional
    public UserFact updateFact(String tenantId, String userId, String factId,
                               String content, String category) {
        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return null;
        }

        if (content == null || content.isBlank()) {
            return null;
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return null;
        }

        UserFact fact = found.get();
        fact.setContent(content);
        fact.setCategory(normalizeCategory(category));
        if (!"ai".equals(fact.getSource())) {
            fact.setSource("user_corrected");
        }
        repository.save(fact);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_UPDATED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return fact;
    }

    @Transactional
    public UserFact updateFactWithTags(String tenantId, String userId, String factId,
                                       String content, String category, List<String> tags) {
        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return null;
        }

        if (content == null || content.isBlank()) {
            return null;
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return null;
        }

        UserFact fact = found.get();
        fact.setContent(content);
        fact.setCategory(normalizeCategory(category));
        if (tags != null) {
            fact.setTags(normalizeTags(tags));
        }
        if (!"ai".equals(fact.getSource())) {
            fact.setSource("user_corrected");
        }
        repository.save(fact);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_UPDATED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return fact;
    }

    @Transactional
    public UserFact addTag(String tenantId, String userId, String factId, String tag) {
        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return null;
        }

        String normalized = tag.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.contains(",")) {
            return null;
        }

        UserFact fact = found.get();
        List<String> currentTags = parseTagList(fact.getTags());
        if (currentTags.contains(normalized)) {
            return fact;
        }
        if (currentTags.size() >= MAX_TAGS_PER_FACT) {
            return null;
        }

        currentTags.add(normalized);
        fact.setTags(String.join(",", currentTags));
        repository.save(fact);
        return fact;
    }

    @Transactional
    public UserFact removeTag(String tenantId, String userId, String factId, String tag) {
        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return null;
        }

        String normalized = tag.strip().toLowerCase(Locale.ROOT);
        UserFact fact = found.get();
        List<String> currentTags = parseTagList(fact.getTags());
        if (!currentTags.remove(normalized)) {
            return fact;
        }
        fact.setTags(String.join(",", currentTags));
        repository.save(fact);
        return fact;
    }

    @Transactional
    public int bulkAddTag(String tenantId, String userId, List<String> factIds, String tag) {
        String normalized = tag.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.contains(",")) {
            return 0;
        }

        List<UserFact> facts = repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
        int updated = 0;
        for (UserFact fact : facts) {
            List<String> tags = parseTagList(fact.getTags());
            if (!tags.contains(normalized) && tags.size() < MAX_TAGS_PER_FACT) {
                tags.add(normalized);
                fact.setTags(String.join(",", tags));
                updated++;
            }
        }
        if (updated > 0) {
            repository.saveAll(facts);
        }
        return updated;
    }

    @Transactional
    public int bulkRemoveTag(String tenantId, String userId, List<String> factIds, String tag) {
        String normalized = tag.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return 0;
        }

        List<UserFact> facts = repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
        int updated = 0;
        for (UserFact fact : facts) {
            List<String> tags = parseTagList(fact.getTags());
            if (tags.remove(normalized)) {
                fact.setTags(String.join(",", tags));
                updated++;
            }
        }
        if (updated > 0) {
            repository.saveAll(facts);
        }
        return updated;
    }

    @Transactional
    public int renameTag(String tenantId, String userId, String oldTag, String newTag) {
        String normalizedOld = oldTag.strip().toLowerCase(Locale.ROOT);
        String normalizedNew = newTag.strip().toLowerCase(Locale.ROOT);
        if (normalizedOld.isEmpty() || normalizedNew.isEmpty()
                || normalizedOld.contains(",") || normalizedNew.contains(",")) {
            return 0;
        }

        List<UserFact> allFacts = repository.findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        int updated = 0;
        for (UserFact fact : allFacts) {
            List<String> tags = parseTagList(fact.getTags());
            int idx = tags.indexOf(normalizedOld);
            if (idx >= 0) {
                tags.set(idx, normalizedNew);
                // Remove duplicate if new tag already existed
                fact.setTags(String.join(",", tags.stream().distinct().toList()));
                updated++;
            }
        }
        if (updated > 0) {
            repository.saveAll(allFacts);
        }
        return updated;
    }

    @Transactional
    public int deleteTag(String tenantId, String userId, String tag) {
        String normalized = tag.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return 0;
        }

        List<UserFact> allFacts = repository.findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        int updated = 0;
        for (UserFact fact : allFacts) {
            List<String> tags = parseTagList(fact.getTags());
            if (tags.remove(normalized)) {
                fact.setTags(String.join(",", tags));
                updated++;
            }
        }
        if (updated > 0) {
            repository.saveAll(allFacts);
        }
        return updated;
    }

    @Transactional(readOnly = true)
    public List<MemoryStatsResponse.TagCount> getUserTags(String tenantId, String userId) {
        List<UserFact> allFacts = repository.findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        Map<String, Long> tagCounts = new HashMap<>();
        for (UserFact fact : allFacts) {
            for (String tag : parseTagList(fact.getTags())) {
                tagCounts.merge(tag, 1L, Long::sum);
            }
        }
        return tagCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> new MemoryStatsResponse.TagCount(e.getKey(), e.getValue()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<UserFact> listFactsByTag(String tenantId, String userId,
                                          String tag, Pageable pageable) {
        return repository.findByTag(tenantId, userId, tag, pageable);
    }

    @Transactional(readOnly = true)
    public MemoryExportResponse exportFacts(String tenantId, String userId) {
        List<UserFact> allFacts = repository.findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        List<MemoryExportEntry> entries = allFacts.stream()
                .map(MemoryExportEntry::from)
                .toList();
        return new MemoryExportResponse(1, tenantId, Instant.now(), entries.size(), entries);
    }

    @Transactional
    public MemoryImportResponse importFacts(String tenantId, String userId,
                                             MemoryImportRequest request) {
        if (request.facts() == null || request.facts().isEmpty()) {
            return new MemoryImportResponse(0, 0, 0, "No facts to import.");
        }

        if (request.facts().size() > MAX_IMPORT_SIZE) {
            return new MemoryImportResponse(0, 0, request.facts().size(),
                    "Import exceeds maximum of " + MAX_IMPORT_SIZE + " facts.");
        }

        // Cross-tenant check
        if (request.tenantId() != null && !request.tenantId().equals(tenantId)) {
            return new MemoryImportResponse(0, 0, request.facts().size(),
                    "These memories were exported from a different organization. Import is not permitted.");
        }

        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        String strategy = request.conflictStrategy() != null ? request.conflictStrategy() : "skip";

        int imported = 0;
        int skipped = 0;
        int failed = 0;

        for (MemoryExportEntry entry : request.facts()) {
            if (activeCount >= MAX_FACTS_PER_USER) {
                failed += request.facts().size() - imported - skipped - failed;
                break;
            }

            if (entry.content() == null || entry.content().isBlank()
                    || entry.content().length() > MAX_CONTENT_LENGTH) {
                failed++;
                continue;
            }

            if ("skip".equals(strategy)) {
                // Check for near-duplicate by exact content match
                boolean duplicate = repository.findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId)
                        .stream()
                        .anyMatch(f -> f.getContent().equalsIgnoreCase(entry.content().strip()));
                if (duplicate) {
                    skipped++;
                    continue;
                }
            }

            UserFact fact = new UserFact(
                    tenantId, userId, entry.content().strip(),
                    normalizeCategory(entry.category()),
                    entry.conversationId(), entry.projectId(), null);
            fact.setSource(entry.source() != null ? entry.source() : "manual");
            if (entry.tags() != null && !entry.tags().isEmpty()) {
                fact.setTags(normalizeTags(entry.tags()));
            }
            repository.save(fact);
            activeCount++;
            imported++;
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.IMPORTED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .build());

        return new MemoryImportResponse(imported, skipped, failed,
                "Import complete: " + imported + " imported, " + skipped + " skipped, " + failed + " failed.");
    }

    @Transactional(readOnly = true)
    public MemoryStatsResponse getStats(String tenantId, String userId) {
        long totalFacts = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        List<Object[]> rawCounts = repository.countByCategory(tenantId, userId);
        Map<String, Long> categoryCounts = new LinkedHashMap<>();
        for (Object[] row : rawCounts) {
            categoryCounts.put((String) row[0], (Long) row[1]);
        }

        List<MemoryStatsResponse.TagCount> topTags = getUserTags(tenantId, userId).stream()
                .limit(5)
                .toList();

        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        long recentlyAdded = repository.countByTenantIdAndUserIdAndForgottenFalseAndCreatedAtAfter(
                tenantId, userId, sevenDaysAgo);
        long recentlyAccessed = repository.countRecentlyAccessed(tenantId, userId, sevenDaysAgo);

        return new MemoryStatsResponse(
                totalFacts, MAX_FACTS_PER_USER, categoryCounts,
                topTags, recentlyAdded, recentlyAccessed);
    }

    @Transactional
    public int batchForget(String tenantId, String userId, List<String> factIds) {
        if (factIds == null || factIds.isEmpty()) {
            return 0;
        }

        List<UserFact> facts = repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
        if (facts.isEmpty()) {
            return 0;
        }

        Instant now = Instant.now();
        for (UserFact fact : facts) {
            fact.setForgotten(true);
            fact.setForgottenAt(now);
        }
        repository.saveAll(facts);

        for (UserFact fact : facts) {
            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_BATCH_FORGOTTEN, AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        }

        return facts.size();
    }

    private List<UserFact> loadVisibleFacts(String tenantId, String userId, String projectId) {
        List<UserFact> globalFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId);
        if (projectId == null) {
            return globalFacts;
        }
        List<UserFact> projectFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, projectId);
        if (projectFacts.isEmpty()) {
            return globalFacts;
        }
        if (globalFacts.isEmpty()) {
            return projectFacts;
        }
        List<UserFact> merged = new ArrayList<>(globalFacts.size() + projectFacts.size());
        int gi = 0;
        int pi = 0;
        while (gi < globalFacts.size() && pi < projectFacts.size()) {
            if (globalFacts.get(gi).getCreatedAt()
                    .compareTo(projectFacts.get(pi).getCreatedAt()) >= 0) {
                merged.add(globalFacts.get(gi++));
            } else {
                merged.add(projectFacts.get(pi++));
            }
        }
        while (gi < globalFacts.size()) {
            merged.add(globalFacts.get(gi++));
        }
        while (pi < projectFacts.size()) {
            merged.add(projectFacts.get(pi++));
        }
        return merged;
    }

    String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return "uncategorized";
        }
        String lower = category.toLowerCase(Locale.ROOT).strip();
        if (KNOWN_CATEGORIES.contains(lower)) {
            return lower;
        }
        return "general";
    }

    String normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return "";
        }
        return tags.stream()
                .map(t -> t.strip().toLowerCase(Locale.ROOT))
                .filter(t -> !t.isEmpty() && !t.contains(","))
                .distinct()
                .limit(MAX_TAGS_PER_FACT)
                .collect(Collectors.joining(","));
    }

    static List<String> parseTagList(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(Arrays.asList(raw.split(",")));
    }
}
