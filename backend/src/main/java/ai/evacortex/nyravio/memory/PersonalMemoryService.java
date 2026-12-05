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
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalMemoryService {

    private static final Logger log = LoggerFactory.getLogger(PersonalMemoryService.class);

    @Deprecated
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
    private final MemoryModuleConfigResolver configResolver;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final MemoryOperationLedger operationLedger;

    public PersonalMemoryService(UserFactRepository repository,
                                 FactCorrectionRepository correctionRepository,
                                 AuditService auditService,
                                 AdvisoryLockService advisoryLockService,
                                 MemoryModuleConfigResolver configResolver,
                                 ProjectAccessPolicy projectAccessPolicy,
                                 MemoryOperationLedger operationLedger) {
        this.repository = repository;
        this.correctionRepository = correctionRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.configResolver = configResolver;
        this.projectAccessPolicy = projectAccessPolicy;
        this.operationLedger = operationLedger;
    }

    @Deprecated
    @Transactional
    public UserFact storeFact(String tenantId, String userId, String content,
                              String category, String conversationId,
                              String projectId, Double confidence) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        OriginAuthor origin = conversationId != null
                ? OriginAuthor.ASSISTANT : OriginAuthor.USER;
        ExtractionMethod method = conversationId != null
                ? ExtractionMethod.TOOL_EXTRACTION : ExtractionMethod.USER_DIRECT;
        MemoryOperationResult result = storeFactV2(
                tenantId, userId, content, category,
                conversationId, projectId, confidence,
                origin, method, null, null, null);
        return result instanceof MemoryOperationResult.Stored s ? s.fact() : null;
    }

    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command) {
        Objects.requireNonNull(command, "command");
        return storeFactV2(
                command.tenantId(), command.userId(), command.content(),
                command.category(), command.conversationId(), command.projectId(),
                command.confidence(), command.originAuthor(),
                command.extractionMethod(), command.sourceReference(),
                command.sourceMessageId(), command.sourceConversationId());
    }

    @Deprecated
    @Transactional
    public MemoryOperationResult storeFactV2(
            String tenantId, String userId, String content,
            String category, String conversationId, String projectId,
            Double confidence, OriginAuthor originAuthor,
            ExtractionMethod extractionMethod, String sourceReference,
            String sourceMessageId, String sourceConversationId) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        if (content == null || content.isBlank()) {
            return new MemoryOperationResult.InvalidInput("content", "must not be blank");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return new MemoryOperationResult.InvalidInput(
                    "content", "exceeds maximum length of " + MAX_CONTENT_LENGTH);
        }

        if (projectId != null && !projectId.isBlank()
                && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return new MemoryOperationResult.Unauthorized("no access to project");
        }

        MemoryOperationLedger.OperationIdentity opId = null;
        if (sourceMessageId != null) {
            opId = operationLedger.computeIdentity(
                    tenantId, userId, "REMEMBER", sourceMessageId,
                    content, projectId);
            Optional<MemoryOperationLedger.PriorOutcome> prior =
                    operationLedger.findPriorOutcome(opId);
            if (prior.isPresent()) {
                return reconstructResult(prior.get(), tenantId, userId);
            }
        }

        NormalizationResult norm = normalizeCategory(category);
        int maxFacts = resolveMaxFacts(tenantId);

        advisoryLockService.acquireLock("memory_quota", tenantId, userId);

        if (sourceMessageId != null && opId != null) {
            Optional<MemoryOperationLedger.PriorOutcome> postLockPrior =
                    operationLedger.findPriorOutcome(opId);
            if (postLockPrior.isPresent()) {
                return reconstructResult(postLockPrior.get(), tenantId, userId);
            }
        }

        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(
                tenantId, userId);
        if (activeCount >= maxFacts) {
            return new MemoryOperationResult.QuotaExceeded((int) activeCount, maxFacts);
        }

        String normalizedContent = content.strip().toLowerCase(Locale.ROOT);
        String effectiveProjectId = projectId != null && !projectId.isBlank()
                ? projectId : null;

        boolean duplicate;
        if (effectiveProjectId == null) {
            duplicate = repository.existsActiveGlobalWithContent(
                    tenantId, userId, normalizedContent);
        } else {
            duplicate = repository.existsActiveProjectWithContent(
                    tenantId, userId, effectiveProjectId, normalizedContent);
        }
        if (duplicate) {
            if (opId != null) {
                operationLedger.recordOutcome(opId, "ALREADY_APPLIED", null);
            }
            return new MemoryOperationResult.AlreadyApplied(null);
        }

        if (sourceMessageId != null
                && repository.existsForgottenWithSourceMessageId(
                        tenantId, userId, sourceMessageId)) {
            if (opId != null) {
                operationLedger.recordOutcome(opId, "RESURRECTION_BLOCKED", null);
            }
            return new MemoryOperationResult.ResurrectionBlocked(null);
        }

        UserFact fact = new UserFact(
                tenantId, userId, content, norm.category(),
                conversationId, projectId, confidence);
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
        fact.setOriginAuthor(originAuthor.toStorageValue());
        fact.setExtractionMethod(extractionMethod.toStorageValue());
        fact.setLastModifiedBy(mapExtractionToActor(extractionMethod).toStorageValue());
        fact.setSource(mapToLegacySource(originAuthor, extractionMethod));
        if (sourceReference != null) {
            fact.setExtractionSourceReference(sourceReference);
        }
        if (sourceMessageId != null) {
            fact.setSourceMessageId(sourceMessageId);
        }
        if (sourceConversationId != null) {
            fact.setSourceConversationId(sourceConversationId);
        }
        if (opId != null) {
            fact.setOriginOperationId(opId.hash());
        }
        repository.save(fact);

        if (opId != null) {
            operationLedger.recordOutcome(opId, "STORED", fact.getId());
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_STORED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    @Deprecated
    @Transactional
    public int forgetByDescription(String tenantId, String userId,
                                   String projectId, String description) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        MemoryOperationResult result = forgetByDescriptionV2(
                tenantId, userId, projectId, description);
        if (result instanceof MemoryOperationResult.Forgotten f) {
            return f.count();
        }
        return 0;
    }

    @Transactional
    public MemoryOperationResult forgetByDescriptionV2(
            String tenantId, String userId,
            String projectId, String description) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        if (projectId != null && !projectId.isBlank()
                && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return new MemoryOperationResult.Unauthorized("no access to project");
        }

        List<UserFact> matches = findMatchesByDescription(
                tenantId, userId, projectId, description);

        if (matches.isEmpty()) {
            return new MemoryOperationResult.NoMatches();
        }

        if (matches.size() >= 2) {
            return new MemoryOperationResult.NeedsClarification(matches);
        }

        UserFact fact = matches.getFirst();

        if (!isHighConfidenceMatch(description, fact.getContent())) {
            return new MemoryOperationResult.NeedsClarification(matches);
        }

        fact.forget(ActorType.ASSISTANT);
        repository.save(fact);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_FORGOTTEN,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Forgotten(List.of(fact), 1);
    }

    static boolean isHighConfidenceMatch(String description, String factContent) {
        if (description == null || factContent == null) {
            return false;
        }
        String normDesc = description.strip().toLowerCase(Locale.ROOT);
        String normFact = factContent.strip().toLowerCase(Locale.ROOT);
        if (normDesc.equals(normFact)) {
            return true;
        }
        String[] descWords = normDesc.split("\\s+");
        String[] factWords = normFact.split("\\s+");
        if (descWords.length < 2) {
            return false;
        }
        int matchedFactWords = 0;
        for (String fw : factWords) {
            for (String dw : descWords) {
                if (fw.equals(dw)) {
                    matchedFactWords++;
                    break;
                }
            }
        }
        double factCoverage = factWords.length > 0
                ? (double) matchedFactWords / factWords.length : 0.0;
        return factCoverage >= 0.5 && descWords.length >= 2;
    }

    List<UserFact> findMatchesByDescription(String tenantId, String userId,
                                             String projectId, String description) {
        if (description == null || description.isBlank()) {
            return List.of();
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
            return List.of();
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
        return matches;
    }

    @Deprecated
    @Transactional
    public boolean forgetById(String tenantId, String userId, String factId) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        MemoryOperationResult result = forgetByIdV2(
                tenantId, userId, factId, null, ActorType.USER);
        return result instanceof MemoryOperationResult.Forgotten;
    }

    @Transactional
    public MemoryOperationResult forgetByIdV2(
            String tenantId, String userId, String factId,
            Long expectedVersion, ActorType actor) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actor, "actor");
        if (actor != ActorType.USER && actor != ActorType.ASSISTANT) {
            throw new IllegalArgumentException(
                    "Forget actor must be USER or ASSISTANT, got: " + actor);
        }

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return new MemoryOperationResult.NotFound();
        }

        UserFact fact = found.get();
        if (expectedVersion != null && expectedVersion != fact.getVersion()) {
            return new MemoryOperationResult.VersionConflict(fact);
        }

        fact.forget(actor);

        try {
            repository.save(fact);
        } catch (ObjectOptimisticLockingFailureException e) {
            log.debug("Optimistic lock conflict on fact forget: {}", factId);
            UserFact current = repository.findByIdAndTenantIdAndUserId(
                    factId, tenantId, userId).orElse(null);
            return new MemoryOperationResult.VersionConflict(current);
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_FORGOTTEN,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Forgotten(List.of(fact), 1);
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
    public List<UserFact> verifyActiveByIds(String tenantId, String userId,
                                             List<String> factIds) {
        if (factIds == null || factIds.isEmpty()) {
            return List.of();
        }
        return repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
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

    @Deprecated
    @Transactional
    public UserFact updateFact(String tenantId, String userId, String factId,
                               String content, String category) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        MemoryOperationResult result = updateFactV2(
                tenantId, userId, factId, content, category,
                null, ActorType.USER);
        return switch (result) {
            case MemoryOperationResult.Corrected c -> c.updated();
            case MemoryOperationResult.Stored s -> s.fact();
            default -> null;
        };
    }

    @Transactional
    public MemoryOperationResult updateFactV2(
            String tenantId, String userId, String factId,
            String content, String category,
            Long expectedVersion, ActorType actor) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actor, "actor");
        if (actor != ActorType.USER && actor != ActorType.ASSISTANT) {
            throw new IllegalArgumentException(
                    "Update actor must be USER or ASSISTANT, got: " + actor);
        }

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty() || found.get().isForgotten()) {
            return new MemoryOperationResult.NotFound();
        }

        if (content == null || content.isBlank()) {
            return new MemoryOperationResult.InvalidInput("content", "must not be blank");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return new MemoryOperationResult.InvalidInput(
                    "content", "exceeds maximum length of " + MAX_CONTENT_LENGTH);
        }

        UserFact fact = found.get();

        if (expectedVersion != null && expectedVersion != fact.getVersion()) {
            return new MemoryOperationResult.VersionConflict(fact);
        }

        NormalizationResult norm = normalizeCategory(category);

        boolean contentWouldChange = !fact.getContent().equals(content);
        boolean categoryWouldChange = !fact.getCategory().equals(norm.category());
        if (!contentWouldChange && !categoryWouldChange) {
            return new MemoryOperationResult.Stored(fact);
        }

        ActorType revisionAuthority = resolveRevisionAuthority(fact);
        if (revisionAuthority == ActorType.USER && actor == ActorType.ASSISTANT) {
            return new MemoryOperationResult.InvalidInput(
                    "actor",
                    "assistant cannot overwrite a user-corrected fact");
        }

        String oldContent = fact.getContent();
        int oldContentVersion = fact.getContentVersion();

        boolean contentChanged = fact.updateContent(content, actor);
        fact.setCategory(norm.category());
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
        fact.setSource(mapToLegacySource(
                OriginAuthor.fromString(fact.getOriginAuthor()),
                ExtractionMethod.CORRECTION));

        try {
            repository.save(fact);
        } catch (ObjectOptimisticLockingFailureException e) {
            log.debug("Optimistic lock conflict on fact update: {}", factId);
            UserFact current = repository.findByIdAndTenantIdAndUserId(
                    factId, tenantId, userId).orElse(null);
            return new MemoryOperationResult.VersionConflict(current);
        }

        if (contentChanged) {
            FactCorrection correction = new FactCorrection(
                    tenantId, userId, fact.getId(), null,
                    oldContent, content,
                    oldContentVersion, fact.getContentVersion(),
                    actor.toStorageValue());
            correctionRepository.save(correction);

            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_CORRECTED,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());

            return new MemoryOperationResult.Corrected(fact, correction);
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_UPDATED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    @Transactional(readOnly = true)
    public MemoryExportResponse exportFacts(String tenantId, String userId) {
        List<MemoryExportEntry> entries = new ArrayList<>();
        int page = 0;
        Page<UserFact> batch;
        do {
            batch = repository.findAllByTenantIdAndUserIdAndForgottenFalse(
                    tenantId, userId, PageRequest.of(page, QUERY_FETCH_LIMIT));
            batch.getContent().stream()
                    .map(MemoryExportEntry::from)
                    .forEach(entries::add);
            page++;
        } while (batch.hasNext());

        return new MemoryExportResponse(2, tenantId, Instant.now(), entries.size(), entries);
    }

    @Transactional
    public MemoryOperationResult.ImportResult importFacts(String tenantId, String userId,
                                                          MemoryImportRequest request) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        int totalInFile = request.facts() != null ? request.facts().size() : 0;
        int fmtVersion = request.version();

        if (request.facts() == null || request.facts().isEmpty()) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, fmtVersion, 0, 0, 0, 0, 0, 0,
                    "No facts to import."));
        }

        if (fmtVersion != 1 && fmtVersion != 2) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, fmtVersion, 0, 0, 0, 0, 0, totalInFile,
                    "Unsupported import version: " + fmtVersion + ". Supported: 1, 2."));
        }

        if (totalInFile > MAX_IMPORT_SIZE) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, fmtVersion, 0, 0, 0, 0, 0, totalInFile,
                    "Import exceeds maximum of " + MAX_IMPORT_SIZE + " facts."));
        }

        if (request.tenantId() != null && !request.tenantId().equals(tenantId)) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, fmtVersion, 0, 0, 0, 0, 0, totalInFile,
                    "These memories were exported from a different organization. "
                            + "Import is not permitted."));
        }

        advisoryLockService.acquireLock("memory_quota", tenantId, userId);
        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        int maxFacts = resolveMaxFacts(tenantId);

        Set<String> batchSeen = new HashSet<>();

        int imported = 0;
        int skippedDuplicate = 0;
        int skippedResurrection = 0;
        int skippedProjectDenied = 0;
        int skippedQuotaExceeded = 0;
        int skippedValidation = 0;

        for (MemoryImportEntry entry : request.facts()) {
            if (entry.content() == null || entry.content().isBlank()
                    || entry.content().length() > MAX_CONTENT_LENGTH) {
                skippedValidation++;
                continue;
            }

            if (activeCount >= maxFacts) {
                skippedQuotaExceeded++;
                continue;
            }

            String normalizedContent = entry.content().strip().toLowerCase(Locale.ROOT);
            String projectId = entry.projectId() != null && !entry.projectId().isBlank()
                    ? entry.projectId() : null;

            String scopeKey = (projectId != null ? projectId : "") + ":" + normalizedContent;
            if (!batchSeen.add(scopeKey)) {
                skippedDuplicate++;
                continue;
            }

            boolean isDuplicate;
            if (projectId == null) {
                isDuplicate = repository.existsActiveGlobalWithContent(
                        tenantId, userId, normalizedContent);
            } else {
                isDuplicate = repository.existsActiveProjectWithContent(
                        tenantId, userId, projectId, normalizedContent);
            }
            if (isDuplicate) {
                skippedDuplicate++;
                continue;
            }

            if (repository.existsForgottenWithContent(tenantId, userId, normalizedContent)) {
                skippedResurrection++;
                continue;
            }

            if (projectId != null
                    && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
                skippedProjectDenied++;
                continue;
            }

            NormalizationResult norm = normalizeCategory(entry.category());
            UserFact fact = new UserFact(
                    tenantId, userId, entry.content().strip(),
                    norm.category(),
                    null, projectId, null);

            fact.setOriginAuthor(OriginAuthor.UNKNOWN.toStorageValue());
            fact.setLastModifiedBy(ActorType.IMPORT.toStorageValue());
            fact.setExtractionMethod(ExtractionMethod.IMPORT.toStorageValue());
            fact.setSource(entry.source() != null ? entry.source() : "import");

            if (norm.metadata() != null) {
                fact.setMetadata(norm.metadata());
            }
            if (entry.originAuthor() != null && !entry.originAuthor().isBlank()) {
                String meta = fact.getMetadata();
                String escapedOrigin = escapeJson(entry.originAuthor());
                String claimedJson = "{\"claimed_origin_author\":\"" + escapedOrigin + "\"}";
                if (meta == null) {
                    fact.setMetadata(claimedJson);
                } else if (meta.endsWith("}")) {
                    fact.setMetadata(meta.substring(0, meta.length() - 1)
                            + ",\"claimed_origin_author\":\"" + escapedOrigin + "\"}");
                } else {
                    fact.setMetadata(claimedJson);
                }
            }

            repository.save(fact);
            activeCount++;
            imported++;
        }

        int skipped = skippedDuplicate + skippedResurrection + skippedProjectDenied
                + skippedQuotaExceeded + skippedValidation;

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.IMPORTED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .build());

        return new MemoryOperationResult.ImportResult(buildImportSummary(
                totalInFile, fmtVersion, imported,
                skippedDuplicate, skippedResurrection, skippedProjectDenied,
                skippedQuotaExceeded, skippedValidation,
                "Import complete: " + imported + " imported, " + skipped + " skipped."));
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
                totalFacts, resolveMaxFacts(tenantId), categoryCounts,
                recentlyAdded, recentlyAccessed);
    }

    @Transactional
    public int batchForget(String tenantId, String userId, List<String> factIds) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        if (factIds == null || factIds.isEmpty()) {
            return 0;
        }

        List<UserFact> facts = repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
        if (facts.isEmpty()) {
            return 0;
        }

        for (UserFact fact : facts) {
            fact.forget(ActorType.USER);
        }
        repository.saveAll(facts);

        for (UserFact fact : facts) {
            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_BATCH_FORGOTTEN,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        }

        return facts.size();
    }

    static final int QUERY_FETCH_LIMIT = 2000;
    private static final Pageable FETCH_PAGE = PageRequest.of(0, QUERY_FETCH_LIMIT);

    private List<UserFact> loadVisibleFacts(String tenantId, String userId, String projectId) {
        List<UserFact> globalFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, FETCH_PAGE);
        if (projectId == null) {
            return globalFacts;
        }
        List<UserFact> projectFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, projectId, FETCH_PAGE);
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


    static final int FAIL_CLOSED_QUOTA = 0;

    private MemoryImportResponse buildImportSummary(
            int totalInFile, int formatVersion, int imported,
            int skippedDuplicate, int skippedResurrection, int skippedProjectDenied,
            int skippedQuotaExceeded, int skippedValidation, String message) {
        int skipped = skippedDuplicate + skippedResurrection + skippedProjectDenied
                + skippedQuotaExceeded + skippedValidation;
        return new MemoryImportResponse(
                totalInFile, imported, skipped,
                skippedDuplicate, skippedResurrection, skippedProjectDenied,
                skippedQuotaExceeded, skippedValidation,
                formatVersion, message);
    }

    int resolveMaxFacts(String tenantId) {
        try {
            MemoryModuleConfig config = configResolver.resolve(tenantId);
            int max = config.maxFactsPerUser();
            if (max < 0) {
                return FAIL_CLOSED_QUOTA;
            }
            return max;
        } catch (Exception e) {
            return FAIL_CLOSED_QUOTA;
        }
    }


    private MemoryOperationResult reconstructResult(
            MemoryOperationLedger.PriorOutcome prior,
            String tenantId, String userId) {
        return switch (prior.outcome()) {
            case "STORED" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    if (fact.isPresent()) {
                        if (fact.get().isForgotten()) {
                            yield new MemoryOperationResult.ResurrectionBlocked(
                                    prior.resultFactId());
                        }
                        yield new MemoryOperationResult.AlreadyApplied(fact.get());
                    }
                }
                yield new MemoryOperationResult.NotFound();
            }
            case "ALREADY_APPLIED" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    if (fact.isPresent()) {
                        if (fact.get().isForgotten()) {
                            yield new MemoryOperationResult.ResurrectionBlocked(
                                    prior.resultFactId());
                        }
                        yield new MemoryOperationResult.AlreadyApplied(fact.get());
                    }
                }
                yield new MemoryOperationResult.NotFound();
            }
            case "RESURRECTION_BLOCKED" ->
                    new MemoryOperationResult.ResurrectionBlocked(prior.resultFactId());
            default ->
                    new MemoryOperationResult.AlreadyApplied(null);
        };
    }

    static ActorType resolveRevisionAuthority(UserFact fact) {
        String lastModifiedBy = fact.getLastModifiedBy();
        if (lastModifiedBy != null && !lastModifiedBy.isBlank()) {
            return ActorType.fromString(lastModifiedBy);
        }
        return ActorType.fromString(fact.getOriginAuthor());
    }

    static ActorType mapExtractionToActor(ExtractionMethod method) {
        return switch (method) {
            case TOOL_EXTRACTION -> ActorType.ASSISTANT;
            case USER_DIRECT, CORRECTION -> ActorType.USER;
            case IMPORT -> ActorType.IMPORT;
            case UNKNOWN -> ActorType.UNKNOWN;
        };
    }

    static String mapToLegacySource(OriginAuthor origin, ExtractionMethod method) {
        if (method == ExtractionMethod.CORRECTION) {
            return "user_corrected";
        }
        if (origin == OriginAuthor.USER) {
            return "manual";
        }
        return "ai";
    }
}
