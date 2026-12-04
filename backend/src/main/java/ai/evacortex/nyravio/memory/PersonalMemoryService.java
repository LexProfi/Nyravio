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
import ai.evacortex.nyravio.common.AdvisoryLockService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalMemoryService {

    static final int MAX_FACTS_PER_USER = 500;
    static final int MAX_CONTENT_LENGTH = 2000;
    static final int MAX_IMPORT_SIZE = 1000;
    public static final int DEFAULT_TOP_K = 10;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 20;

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
    private final FactCorrectionRepository correctionRepository;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;

    public PersonalMemoryService(UserFactRepository repository,
                                 FactCorrectionRepository correctionRepository,
                                 AuditService auditService,
                                 AdvisoryLockService advisoryLockService) {
        this.repository = repository;
        this.correctionRepository = correctionRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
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

        NormalizationResult norm = normalizeCategory(category);

        advisoryLockService.acquireLock("fact_quota", tenantId, userId);
        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        if (activeCount >= MAX_FACTS_PER_USER) {
            return null;
        }

        UserFact fact = new UserFact(
                tenantId, userId, content, norm.category(),
                conversationId, projectId, confidence);
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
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
    public List<UserFact> verifyActiveByContent(String tenantId, String userId,
                                                 String projectId,
                                                 List<String> factContents) {
        if (factContents == null || factContents.isEmpty()) {
            return List.of();
        }
        List<UserFact> visibleFacts = loadVisibleFacts(tenantId, userId, projectId);
        if (visibleFacts.isEmpty()) {
            return List.of();
        }

        // Build a lookup from trimmed lowercase content to the active fact.
        Map<String, UserFact> activeLookup = new LinkedHashMap<>();
        for (UserFact fact : visibleFacts) {
            activeLookup.putIfAbsent(
                    fact.getContent().strip().toLowerCase(Locale.ROOT), fact);
        }

        // Preserve insertion order of the original assembled list, dropping
        // any facts that are no longer active (forgotten or deleted).
        List<UserFact> verified = new ArrayList<>(factContents.size());
        for (String content : factContents) {
            UserFact match = activeLookup.get(
                    content.strip().toLowerCase(Locale.ROOT));
            if (match != null) {
                verified.add(match);
            }
        }
        return verified;
    }

    @Transactional(readOnly = true)
    public long countActiveFacts(String tenantId, String userId) {
        return repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
    }

    @Transactional(readOnly = true)
    public Page<UserFact> listFacts(String tenantId, String userId,
                                     String search, String category, Pageable pageable) {
        pageable = capPageSize(pageable);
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
        String oldContent = fact.getContent();
        NormalizationResult norm = normalizeCategory(category);
        fact.setContent(content);
        fact.setCategory(norm.category());
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
        if (!"ai".equals(fact.getSource())) {
            fact.setSource("user_corrected");
        }
        repository.save(fact);

        if (!oldContent.equals(content)) {
            correctionRepository.save(new FactCorrection(
                    tenantId, userId, fact.getId(), null, oldContent, content));

            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_CORRECTED,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        } else {
            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_UPDATED,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        }

        return fact;
    }

    @Transactional(readOnly = true)
    public MemoryExportResponse exportFacts(String tenantId, String userId) {
        long totalCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        List<UserFact> allFacts = repository.findAllByTenantIdAndUserIdAndForgottenFalse(
                tenantId, userId, FACT_LIMIT).getContent();
        List<MemoryExportEntry> entries = allFacts.stream()
                .map(MemoryExportEntry::from)
                .toList();
        return new MemoryExportResponse(1, tenantId, Instant.now(), (int) totalCount, entries);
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

        advisoryLockService.acquireLock("fact_quota", tenantId, userId);
        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);

        Set<String> existingContent = repository
                .findAllByTenantIdAndUserIdAndForgottenFalse(tenantId, userId, FACT_LIMIT)
                .getContent().stream()
                .map(f -> f.getContent().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(HashSet::new));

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

            // Skip near-duplicates by exact content match
            String normalizedContent = entry.content().strip().toLowerCase(Locale.ROOT);
            if (existingContent.contains(normalizedContent)) {
                skipped++;
                continue;
            }

            NormalizationResult norm = normalizeCategory(entry.category());
            UserFact fact = new UserFact(
                    tenantId, userId, entry.content().strip(),
                    norm.category(),
                    entry.conversationId(), entry.projectId(), null);
            if (norm.metadata() != null) {
                fact.setMetadata(norm.metadata());
            }
            fact.setSource(entry.source() != null ? entry.source() : "manual");
            repository.save(fact);
            existingContent.add(normalizedContent);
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

        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        long recentlyAdded = repository.countByTenantIdAndUserIdAndForgottenFalseAndCreatedAtAfter(
                tenantId, userId, sevenDaysAgo);
        long recentlyAccessed = repository.countRecentlyAccessed(tenantId, userId, sevenDaysAgo);

        return new MemoryStatsResponse(
                totalFacts, MAX_FACTS_PER_USER, categoryCounts,
                recentlyAdded, recentlyAccessed);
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

    private static final Pageable FACT_LIMIT = PageRequest.of(0, MAX_FACTS_PER_USER);

    private List<UserFact> loadVisibleFacts(String tenantId, String userId, String projectId) {
        List<UserFact> globalFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, FACT_LIMIT);
        if (projectId == null) {
            return globalFacts;
        }
        List<UserFact> projectFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, projectId, FACT_LIMIT);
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

    record NormalizationResult(String category, String metadata) {}

    NormalizationResult normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return new NormalizationResult("uncategorized", null);
        }
        String lower = category.toLowerCase(Locale.ROOT).strip();
        if (KNOWN_CATEGORIES.contains(lower)) {
            return new NormalizationResult(lower, null);
        }
        return new NormalizationResult("general",
                "{\"originalCategory\":\"" + escapeJson(category.strip()) + "\"}");
    }

    @Transactional(readOnly = true)
    public Page<FactCorrection> listCorrections(String tenantId, String userId,
                                                 Pageable pageable) {
        pageable = capPageSize(pageable);
        return correctionRepository
                .findAllByTenantIdAndUserIdOrderByCorrectedAtDesc(tenantId, userId, pageable);
    }

    @Transactional(readOnly = true)
    public List<FactCorrection> listCorrectionsForFact(String tenantId, String userId,
                                                        String factId) {
        return correctionRepository
                .findAllByOriginalFactIdAndTenantIdAndUserId(
                        factId, tenantId, userId, PageRequest.of(0, 200));
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static Pageable capPageSize(Pageable pageable) {
        int size = pageable.getPageSize();
        if (size > MAX_PAGE_SIZE) {
            size = DEFAULT_PAGE_SIZE;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }
}
