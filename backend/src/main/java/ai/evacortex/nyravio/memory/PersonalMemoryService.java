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
import ai.evacortex.nyravio.memory.UserFactRepository.ActiveFactKey;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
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
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
    private final MemoryModuleConfigResolver configResolver;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final MemoryOperationPolicy operationPolicy;
    private final MemoryGroundingService groundingService;
    private final MemoryOperationLedger operationLedger;
    private final MemoryVectorService vectorService;

    public PersonalMemoryService(UserFactRepository repository,
                                 FactCorrectionRepository correctionRepository,
                                 AuditService auditService,
                                 AdvisoryLockService advisoryLockService,
                                 MemoryModuleConfigResolver configResolver,
                                 ProjectAccessPolicy projectAccessPolicy,
                                 MemoryOperationPolicy operationPolicy,
                                 MemoryGroundingService groundingService,
                                 MemoryOperationLedger operationLedger,
                                 MemoryVectorService vectorService) {
        this.repository = repository;
        this.correctionRepository = correctionRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.configResolver = configResolver;
        this.projectAccessPolicy = projectAccessPolicy;
        this.operationPolicy = operationPolicy;
        this.groundingService = groundingService;
        this.operationLedger = operationLedger;
        this.vectorService = vectorService;
    }

    // ---- Structured store operations ----

    /**
     * Stores a fact using the typed command. Advisory lock serializes
     * all memory mutations for the same user, ensuring quota atomicity,
     * deduplication consistency, and declaration-order execution for
     * dependent tool calls.
     */
    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command) {
        MemoryOperationResult validation = validateStoreInput(command);
        if (validation != null) {
            return validation;
        }

        // Policy gate: checked before advisory lock and relation handling
        MemoryOperationResult policyResult = checkStorePolicy(command);
        if (policyResult != null) {
            return policyResult;
        }

        // Project authorization: verify caller has access to the target project
        if (command.projectId() != null
                && !projectAccessPolicy.canAccess(
                        command.tenantId(), command.userId(), command.projectId())) {
            return new MemoryOperationResult.PolicyDenied(
                    "No access to target project");
        }

        advisoryLockService.acquireLock("memory_mutation", command.tenantId(), command.userId());

        // Operation identity replay detection (tool-dispatched only).
        // Returns the canonical outcome recorded during the original execution.
        if (command instanceof StoreFactCommand.ToolRemember tool
                && tool.operationId() != null) {
            Optional<MemoryOperationLedger.CanonicalOutcome> canonical =
                    operationLedger.findOutcome(
                            tool.operationId(), tool.tenantId(), tool.userId());
            if (canonical.isPresent()) {
                String replayHash = computeStorePayloadHash(tool);
                return replayCanonicalOutcome(canonical.get(),
                        tool.tenantId(), tool.userId(), replayHash);
            }
        }

        // ToolRemember requires valid grounding: sourceMessageId and
        // revision are mandatory. Null bypasses are not permitted.
        if (command instanceof StoreFactCommand.ToolRemember tool) {
            if (tool.sourceMessageId() == null || tool.sourceMessageId().isBlank()) {
                return new MemoryOperationResult.GroundingFailed(
                        "source_message_id_required");
            }
            if (tool.sourceMessageRevision() == null) {
                return new MemoryOperationResult.GroundingFailed(
                        "source_message_revision_required");
            }
            MemoryGroundingService.GroundingResult recheck =
                    groundingService.verifySource(
                            tool.sourceMessageId(), tool.tenantId(),
                            tool.userId(), tool.conversationId(),
                            null, tool.sourceMessageRevision());
            if (!recheck.valid()) {
                return new MemoryOperationResult.GroundingFailed(recheck.reason());
            }
        }

        MemoryModuleConfig config = configResolver.resolve();
        int maxFacts = config.maxFactsPerUser();

        // Handle relation-based operations
        if (command instanceof StoreFactCommand.ToolRemember tool && tool.relation() != null) {
            return handleRelation(tool, maxFacts);
        }

        // Deduplication: check for content-identical active facts in the same scope
        List<UserFact> duplicates = repository.findActiveByContentAndScope(
                command.tenantId(), command.userId(),
                command.content(), command.projectId());
        if (!duplicates.isEmpty()) {
            return new MemoryOperationResult.NoChange(duplicates.getFirst());
        }

        // Quota check
        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(
                command.tenantId(), command.userId());
        if (activeCount >= maxFacts) {
            return new MemoryOperationResult.QuotaExceeded(activeCount, maxFacts);
        }

        NormalizationResult norm = normalizeCategory(command.category());

        String conversationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.conversationId() : null;
        String sourceConversationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.conversationId() : null;
        String sourceMessageId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.sourceMessageId() : null;
        Integer sourceMessageRevision = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.sourceMessageRevision() : null;
        String operationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.operationId() : null;

        UserFact fact = UserFact.withProvenance(
                command.tenantId(), command.userId(),
                command.content(), norm.category(),
                conversationId, command.projectId(),
                command.confidence(),
                command.originAuthor(), command.extractionMethod(),
                command.extractionMethod() == ExtractionMethod.USER_DIRECT
                        ? ActorType.USER : ActorType.ASSISTANT,
                sourceConversationId, sourceMessageId, sourceMessageRevision);
        fact.setOperationId(operationId);

        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }

        repository.save(fact);

        String payloadHash = command instanceof StoreFactCommand.ToolRemember tool
                ? computeStorePayloadHash(tool) : null;
        operationLedger.recordOutcome(operationId,
                command.tenantId(), command.userId(),
                MemoryOperationLedger.OutcomeType.STORED,
                fact.getId(), null, payloadHash);

        // Schedule vector indexing after transaction commit (outside advisory lock)
        scheduleVectorIndex(fact);

        auditService.record(
                AuditEntry.builder(command.tenantId(),
                                AuditAction.FACT_STORED, AuditResourceType.USER_FACT)
                        .actorId(command.userId())
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    /**
     * Legacy store convenience for callers that only need UserDirect.
     * ToolRemember commands must use the structured {@link #storeFact(StoreFactCommand)}
     * path with valid grounding context.
     */
    @Transactional
    public UserFact storeFact(String tenantId, String userId, String content,
                              String category, String projectId, Double confidence) {
        StoreFactCommand command = new StoreFactCommand.UserDirect(
                tenantId, userId, content, category,
                projectId, confidence);
        MemoryOperationResult result = storeFact(command);
        return switch (result) {
            case MemoryOperationResult.Stored stored -> stored.fact();
            default -> null;
        };
    }

    @Transactional
    public MemoryOperationResult forgetByDescription(String tenantId, String userId,
                                                      String projectId,
                                                      String description) {
        return forgetByDescription(tenantId, userId, projectId, description, null, null);
    }

    /**
     * Forgets a fact matching the description. When operationId is provided
     * (tool-dispatched path), enables replay detection, records a
     * FORGOTTEN outcome in the operation ledger, and enforces
     * auto-extraction policy. Manual callers use the manual forget
     * contract which permits operation under SUSPENDED state.
     */
    @Transactional
    public MemoryOperationResult forgetByDescription(String tenantId, String userId,
                                                      String projectId,
                                                      String description,
                                                      String operationId,
                                                      String conversationId) {
        // Defense-in-depth: tool path checks auto-extraction (strict),
        // manual path checks manual-forget (lenient, allows SUSPENDED)
        if (operationId != null) {
            MemoryOperationPolicy.PolicyDecision policy =
                    operationPolicy.checkAutoExtraction(tenantId, conversationId);
            if (!policy.allowed()) {
                return new MemoryOperationResult.PolicyDenied(policy.reason());
            }
        } else {
            MemoryOperationPolicy.PolicyDecision policy =
                    operationPolicy.checkManualForget(tenantId);
            if (!policy.allowed()) {
                return new MemoryOperationResult.PolicyDenied(policy.reason());
            }
        }

        if (description == null || description.isBlank()) {
            return new MemoryOperationResult.InvalidInput("description_required");
        }

        advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

        // Replay detection: return canonical outcome if already executed
        if (operationId != null) {
            Optional<MemoryOperationLedger.CanonicalOutcome> canonical =
                    operationLedger.findOutcome(operationId, tenantId, userId);
            if (canonical.isPresent()) {
                String replayHash = MemoryOperationLedger.computePayloadHash(
                        tenantId, userId, description, projectId);
                return replayCanonicalOutcome(canonical.get(),
                        tenantId, userId, replayHash);
            }
        }

        List<UserFact> activeFacts = filterAccessible(
                loadVisibleFacts(tenantId, userId, projectId), tenantId, userId);

        String[] rawKeywords = description.toLowerCase(Locale.ROOT).split("\\s+");
        List<String> keywords = new ArrayList<>();
        for (String kw : rawKeywords) {
            if (!kw.isEmpty()) {
                keywords.add(kw);
            }
        }
        if (keywords.isEmpty()) {
            return new MemoryOperationResult.NoMatches();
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
            return new MemoryOperationResult.NoMatches();
        }

        // Ambiguous match: multiple distinct results require clarification
        if (matches.size() > 1) {
            List<MemoryOperationResult.FactSummary> candidates = matches.stream()
                    .map(f -> new MemoryOperationResult.FactSummary(
                            f.getId(), f.getContent(), f.getCategory()))
                    .toList();
            return new MemoryOperationResult.NeedsClarification(candidates);
        }

        // Single high-confidence match — forget it
        UserFact fact = matches.getFirst();
        forgetSingleFact(fact, tenantId, userId, ActorType.ASSISTANT);

        // Record FORGOTTEN outcome for tool-dispatched operations
        String payloadHash = MemoryOperationLedger.computePayloadHash(
                tenantId, userId, description, projectId);
        operationLedger.recordOutcome(operationId, tenantId, userId,
                MemoryOperationLedger.OutcomeType.FORGOTTEN,
                fact.getId(), null, payloadHash);

        return new MemoryOperationResult.Forgotten(1);
    }

    @Transactional
    public MemoryOperationResult forgetById(String tenantId, String userId,
                                             String factId, Integer expectedVersion) {
        MemoryOperationPolicy.PolicyDecision forgetPolicy =
                operationPolicy.checkManualForget(tenantId);
        if (!forgetPolicy.allowed()) {
            return new MemoryOperationResult.PolicyDenied(forgetPolicy.reason());
        }

        advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty()) {
            return new MemoryOperationResult.NotFound();
        }

        UserFact fact = found.get();
        if (fact.isForgotten()) {
            return new MemoryOperationResult.AlreadyForgotten();
        }
        if (expectedVersion != null && expectedVersion != fact.getVersion()) {
            return new MemoryOperationResult.VersionConflict(fact.getVersion());
        }

        forgetSingleFact(fact, tenantId, userId, ActorType.USER);
        return new MemoryOperationResult.Forgotten(1);
    }

    /** Legacy forgetById without version check. */
    @Transactional
    public boolean forgetById(String tenantId, String userId, String factId) {
        MemoryOperationResult result = forgetById(tenantId, userId, factId, null);
        return result instanceof MemoryOperationResult.Forgotten;
    }

    @Transactional
    public MemoryOperationResult updateFact(String tenantId, String userId,
                                             String factId, String content,
                                             String category,
                                             Integer expectedVersion) {
        MemoryOperationPolicy.PolicyDecision editPolicy =
                operationPolicy.checkManualEdit(tenantId);
        if (!editPolicy.allowed()) {
            return new MemoryOperationResult.PolicyDenied(editPolicy.reason());
        }

        if (content == null || content.isBlank()) {
            return new MemoryOperationResult.InvalidInput("content_required");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            return new MemoryOperationResult.InvalidInput("content_too_long");
        }

        advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty()) {
            return new MemoryOperationResult.NotFound();
        }
        UserFact fact = found.get();
        if (fact.isForgotten()) {
            return new MemoryOperationResult.NotFound();
        }
        // Project authorization: reject edit on project-scoped facts
        // where the user lost access
        if (fact.getProjectId() != null
                && !projectAccessPolicy.canAccess(tenantId, userId,
                        fact.getProjectId())) {
            return new MemoryOperationResult.NotFound();
        }
        if (expectedVersion != null && expectedVersion != fact.getVersion()) {
            return new MemoryOperationResult.VersionConflict(fact.getVersion());
        }

        String oldContent = fact.getContent();
        NormalizationResult norm = normalizeCategory(category);

        // No-op edit: unchanged content does not increment version
        if (oldContent.equals(content) && fact.getCategory().equals(norm.category())) {
            return new MemoryOperationResult.NoChange(fact);
        }

        fact.setContent(content);
        fact.setCategory(norm.category());
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
        fact.setLastModifiedBy(ActorType.USER);
        fact.setSource("user_corrected");
        fact.incrementVersion();
        repository.save(fact);

        // Re-index vector when content changes (after commit)
        if (!oldContent.equals(content)) {
            scheduleVectorIndex(fact);
        }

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

        return new MemoryOperationResult.Edited(fact);
    }

    /** Legacy updateFact without version check. */
    @Transactional
    public UserFact updateFact(String tenantId, String userId, String factId,
                               String content, String category) {
        MemoryOperationResult result = updateFact(
                tenantId, userId, factId, content, category, null);
        return switch (result) {
            case MemoryOperationResult.Edited edited -> edited.fact();
            case MemoryOperationResult.NoChange nc -> {
                // Return the unchanged fact for backward compatibility
                yield repository.findByIdAndTenantIdAndUserId(factId, tenantId, userId)
                        .orElse(null);
            }
            default -> null;
        };
    }

    // ---- Retrieval ----

    /**
     * Hybrid retrieval: combines semantic similarity (when available) with
     * lexical keyword scoring. When the vector service is unavailable or the
     * embedding call fails, falls back to pure lexical retrieval.
     *
     * <p>Semantic scores and lexical scores are combined via rank fusion:
     * each fact receives a combined score of {@code semanticRank + lexicalRank},
     * with lower combined rank being better (reciprocal rank fusion).
     */
    public List<UserFact> retrieveForContext(String tenantId, String userId,
                                             String projectId, String query,
                                             int topK, String conversationId) {
        // Policy gate: skip if memory module is not active
        MemoryModuleConfig config = configResolver.resolve();
        if (!config.enabled()) {
            return List.of();
        }

        // Effective recall policy: apply the same auto-recall check that
        // the revalidation stage uses, so retrieval respects policy even
        // before the first dispatch.
        MemoryOperationPolicy.PolicyDecision recallDecision =
                operationPolicy.checkAutoRecall(tenantId, conversationId);
        if (!recallDecision.allowed()) {
            return List.of();
        }

        List<UserFact> activeFacts = new ArrayList<>(filterAccessible(
                loadVisibleFacts(tenantId, userId, projectId), tenantId, userId));

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        // Project precedence in exact dedup: project-scoped facts matching the
        // requested project take precedence over global duplicates.
        if (projectId != null) {
            activeFacts.sort((a, b) -> {
                boolean aProject = projectId.equals(a.getProjectId());
                boolean bProject = projectId.equals(b.getProjectId());
                if (aProject != bProject) return aProject ? -1 : 1;
                return 0;
            });
        }
        Set<String> seenContent = new HashSet<>();
        List<UserFact> deduped = new ArrayList<>();
        for (UserFact fact : activeFacts) {
            String normalized = fact.getContent().toLowerCase(Locale.ROOT).strip();
            if (seenContent.add(normalized)) {
                deduped.add(fact);
            }
        }
        activeFacts = deduped;

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        double minRelevance = config.minRelevanceScore();

        // Lexical scoring
        Map<String, Double> lexicalScores = scoreLexical(activeFacts, query);

        // Semantic scoring (graceful degradation if unavailable)
        Map<String, Double> semanticScores = scoreSemantic(
                tenantId, activeFacts, query, topK * 2, minRelevance);

        // Hybrid fusion: reciprocal rank fusion (k=60)
        List<UserFact> ranked = rankFusion(activeFacts, lexicalScores,
                semanticScores, topK);

        if (ranked.isEmpty()) {
            return List.of();
        }

        return ranked;
    }

    private Map<String, Double> scoreLexical(List<UserFact> facts, String query) {
        String[] keywords = query.toLowerCase(Locale.ROOT).split("\\s+");
        Map<String, Double> scores = new LinkedHashMap<>();

        for (UserFact fact : facts) {
            String lower = fact.getContent().toLowerCase(Locale.ROOT);
            int matchCount = 0;
            for (String keyword : keywords) {
                if (!keyword.isEmpty() && lower.contains(keyword)) {
                    matchCount++;
                }
            }
            if (matchCount > 0) {
                scores.put(fact.getId(), (double) matchCount / keywords.length);
            }
        }
        return scores;
    }

    private static final int MAX_RECOVERY_PER_REQUEST = 5;

    private Map<String, Double> scoreSemantic(String tenantId, List<UserFact> facts,
                                               String query, int maxResults,
                                               double minRelevance) {
        if (!vectorService.isAvailable(tenantId)) {
            return Map.of();
        }
        List<String> factIds = facts.stream().map(UserFact::getId).toList();
        Map<String, Integer> versionMap = facts.stream()
                .collect(Collectors.toMap(UserFact::getId, UserFact::getVersion));
        List<MemoryVectorService.ScoredFactId> results =
                vectorService.findSimilar(tenantId, factIds, versionMap, query, maxResults);
        Map<String, Double> scores = new LinkedHashMap<>();
        for (MemoryVectorService.ScoredFactId scored : results) {
            if (scored.similarity() >= minRelevance) {
                scores.put(scored.factId(), scored.similarity());
            }
        }
        // Limited recovery: re-index facts with missing, stale, or incompatible
        // vectors based on actual storage state, not top-K set difference.
        List<String> needsReindex = vectorService.findFactIdsNeedingReindex(
                tenantId, factIds, versionMap);
        if (!needsReindex.isEmpty()) {
            Map<String, UserFact> factById = facts.stream()
                    .collect(Collectors.toMap(UserFact::getId, f -> f));
            int limit = Math.min(needsReindex.size(), MAX_RECOVERY_PER_REQUEST);
            for (int i = 0; i < limit; i++) {
                UserFact f = factById.get(needsReindex.get(i));
                if (f != null) {
                    try {
                        vectorService.indexFact(f);
                    } catch (Exception e) {
                        // Recovery is best-effort; lexical scoring still works
                    }
                }
            }
        }
        return scores;
    }

    /**
     * Reciprocal Rank Fusion (RRF) with k=60. Facts that appear in both
     * semantic and lexical rankings receive boosted combined scores.
     * Facts with zero lexical AND zero semantic score are excluded.
     */
    private List<UserFact> rankFusion(List<UserFact> candidates,
                                       Map<String, Double> lexicalScores,
                                       Map<String, Double> semanticScores,
                                       int topK) {
        final int K = 60;

        // Build ranked lists (sorted by score descending)
        List<String> lexicalRank = lexicalScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .toList();
        List<String> semanticRank = semanticScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .toList();

        Map<String, Double> rrfScores = new LinkedHashMap<>();
        for (int i = 0; i < lexicalRank.size(); i++) {
            String id = lexicalRank.get(i);
            rrfScores.merge(id, 1.0 / (K + i + 1), Double::sum);
        }
        for (int i = 0; i < semanticRank.size(); i++) {
            String id = semanticRank.get(i);
            rrfScores.merge(id, 1.0 / (K + i + 1), Double::sum);
        }

        if (rrfScores.isEmpty()) {
            return List.of();
        }

        // Build ID → fact lookup
        Map<String, UserFact> byId = new LinkedHashMap<>();
        for (UserFact f : candidates) {
            byId.put(f.getId(), f);
        }

        List<UserFact> result = rrfScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(topK)
                .map(e -> byId.get(e.getKey()))
                .filter(f -> f != null)
                .toList();

        return result;
    }

    @Transactional(readOnly = true)
    public long countActiveFacts(String tenantId, String userId) {
        return repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
    }

    @Transactional(readOnly = true)
    public Page<UserFact> listFacts(String tenantId, String userId,
                                     String search, String category, Pageable pageable) {
        MemoryOperationPolicy.PolicyDecision viewPolicy =
                operationPolicy.checkListView(tenantId);
        if (!viewPolicy.allowed()) {
            return Page.empty();
        }

        pageable = capPageSize(pageable);

        // Project access filtering applied consistently to all query paths
        Specification<UserFact> spec = UserFactSpecifications.base(tenantId, userId);
        List<String> accessibleProjectIds = resolveAccessibleProjectIds(tenantId, userId);
        spec = spec.and(UserFactSpecifications.accessibleProjects(accessibleProjectIds));

        if (search != null && !search.isBlank()) {
            spec = spec.and(UserFactSpecifications.contentSearch(search));
        }
        if (category != null && !category.isBlank()) {
            spec = spec.and(UserFactSpecifications.category(category));
        }

        return repository.findAll(spec, pageable);
    }

    // ---- Import / Export ----

    @Transactional(readOnly = true)
    public MemoryExportResponse exportFacts(String tenantId, String userId) {
        MemoryOperationPolicy.PolicyDecision exportPolicy =
                operationPolicy.checkExport(tenantId);
        if (!exportPolicy.allowed()) {
            return new MemoryExportResponse(MemoryExportResponse.FORMAT_VERSION, tenantId, Instant.now(), 0, List.of());
        }

        // Apply specifications at the query level so project-inaccessible
        // facts do not consume the limit.
        Specification<UserFact> spec = UserFactSpecifications.base(tenantId, userId)
                .and(UserFactSpecifications.accessibleProjects(
                        resolveAccessibleProjectIds(tenantId, userId)));
        List<UserFact> accessibleFacts = repository.findAll(spec, FACT_LIMIT).getContent();

        List<MemoryExportEntry> entries = accessibleFacts.stream()
                .map(MemoryExportEntry::from)
                .toList();
        return new MemoryExportResponse(MemoryExportResponse.FORMAT_VERSION, tenantId, Instant.now(),
                accessibleFacts.size(), entries);
    }

    @Transactional
    public MemoryImportResponse importFacts(String tenantId, String userId,
                                             MemoryImportRequest request) {
        MemoryOperationPolicy.PolicyDecision importPolicy =
                operationPolicy.checkImport(tenantId);
        if (!importPolicy.allowed()) {
            return new MemoryImportResponse(0, 0, 0,
                    "Import denied: " + importPolicy.reason());
        }

        if (request.version() != MemoryExportResponse.FORMAT_VERSION) {
            return new MemoryImportResponse(0, 0, request.facts() == null ? 0 : request.facts().size(),
                    "Unsupported memory format version. Expected version " + MemoryExportResponse.FORMAT_VERSION + ".");
        }
        if (request.facts() == null || request.facts().isEmpty()) {
            return new MemoryImportResponse(0, 0, 0, "No facts to import.");
        }
        if (request.facts().size() > MAX_IMPORT_SIZE) {
            return new MemoryImportResponse(0, 0, request.facts().size(),
                    "Import exceeds maximum of " + MAX_IMPORT_SIZE + " facts.");
        }
        if (request.tenantId() != null && !request.tenantId().equals(tenantId)) {
            return new MemoryImportResponse(0, 0, request.facts().size(),
                    "These memories were exported from a different organization. Import is not permitted.");
        }

        advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

        int maxFacts = configResolver.resolve().maxFactsPerUser();
        // Below quota this projection contains every active key. At quota no insert is permitted.
        List<ActiveFactKey> active = maxFacts > 0
                ? repository.findKeysByTenantIdAndUserIdAndForgottenFalse(tenantId, userId, PageRequest.of(0, maxFacts))
                : List.of();
        Set<ActiveFactKey> seen = new HashSet<>(active);
        Map<String, Boolean> projectAccess = new LinkedHashMap<>();
        int duplicates = 0;
        int unavailable = 0;
        int overQuota = 0;
        int failed = 0;
        List<UserFact> importedFacts = new ArrayList<>();

        for (MemoryExportEntry entry : request.facts()) {
            if (entry == null || entry.content() == null || entry.content().isBlank()
                    || entry.content().length() > MAX_CONTENT_LENGTH
                    || (entry.conversationId() != null && entry.conversationId().length() > 255)) {
                failed++;
                continue;
            }
            if (active.size() + importedFacts.size() >= maxFacts) {
                overQuota++;
                continue;
            }
            if (entry.projectId() != null && !projectAccess.computeIfAbsent(entry.projectId(),
                    id -> projectAccessPolicy.canAccess(tenantId, userId, id))) {
                unavailable++;
                continue;
            }
            if (!seen.add(new ActiveFactKey(entry.projectId(), entry.content()))) {
                duplicates++;
                continue;
            }

            NormalizationResult norm = normalizeCategory(entry.category());
            UserFact fact = UserFact.withProvenance(
                    tenantId, userId, entry.content().strip(), norm.category(),
                    entry.conversationId(), entry.projectId(), null,
                    OriginAuthor.UNKNOWN, ExtractionMethod.IMPORT,
                    ActorType.IMPORT, null, null, null);
            if (norm.metadata() != null) {
                fact.setMetadata(norm.metadata());
            }
            repository.save(fact);
            importedFacts.add(fact);
        }

        // Schedule batch vector indexing after commit
        scheduleVectorBatchIndex(importedFacts);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.IMPORTED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .build());

        int imported = importedFacts.size();
        int skipped = duplicates + unavailable + overQuota;
        return new MemoryImportResponse(imported, skipped, failed,
                "%d imported, %d skipped (duplicates: %d, unavailable projects: %d, quota: %d), %d invalid."
                        .formatted(imported, skipped, duplicates, unavailable, overQuota, failed));
    }

    // ---- Stats ----

    @Transactional(readOnly = true)
    public MemoryStatsResponse getStats(String tenantId, String userId) {
        MemoryOperationPolicy.PolicyDecision viewPolicy =
                operationPolicy.checkListView(tenantId);
        if (!viewPolicy.allowed()) {
            return new MemoryStatsResponse(0, 0, Map.of(), 0, 0);
        }

        // Project access filtering applied to all stat counts
        Specification<UserFact> spec = UserFactSpecifications.base(tenantId, userId)
                .and(UserFactSpecifications.accessibleProjects(
                        resolveAccessibleProjectIds(tenantId, userId)));

        List<UserFact> accessibleFacts = repository.findAll(spec);
        long totalFacts = accessibleFacts.size();

        Map<String, Long> categoryCounts = accessibleFacts.stream()
                .collect(Collectors.groupingBy(
                        UserFact::getCategory, LinkedHashMap::new, Collectors.counting()));

        MemoryModuleConfig config = configResolver.resolve();
        int maxFacts = config.maxFactsPerUser();

        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        long recentlyAdded = accessibleFacts.stream()
                .filter(f -> f.getCreatedAt().isAfter(sevenDaysAgo))
                .count();
        long recentlyAccessed = accessibleFacts.stream()
                .filter(f -> f.getLastAccessedAt() != null
                        && f.getLastAccessedAt().isAfter(sevenDaysAgo))
                .count();

        return new MemoryStatsResponse(
                totalFacts, maxFacts, categoryCounts,
                recentlyAdded, recentlyAccessed);
    }

    // ---- Batch operations ----

    @Transactional
    public MemoryOperationResult batchForget(String tenantId, String userId,
                                              List<String> factIds) {
        MemoryOperationPolicy.PolicyDecision forgetPolicy =
                operationPolicy.checkManualForget(tenantId);
        if (!forgetPolicy.allowed()) {
            return new MemoryOperationResult.PolicyDenied(forgetPolicy.reason());
        }

        if (factIds == null || factIds.isEmpty()) {
            return new MemoryOperationResult.BatchForgetResult(0);
        }

        advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

        List<UserFact> facts = repository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                factIds, tenantId, userId);
        if (facts.isEmpty()) {
            return new MemoryOperationResult.BatchForgetResult(0);
        }

        Instant now = Instant.now();
        for (UserFact fact : facts) {
            fact.setForgotten(true);
            fact.setForgottenAt(now);
            fact.setForgottenBy(ActorType.USER);
            fact.incrementVersion();
        }
        repository.saveAll(facts);

        for (UserFact fact : facts) {
            vectorService.removeFact(fact.getId());
            auditService.record(
                    AuditEntry.builder(tenantId,
                                    AuditAction.FACT_BATCH_FORGOTTEN,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());
        }

        return new MemoryOperationResult.BatchForgetResult(facts.size());
    }

    /** Legacy batch forget returning int. */
    @Transactional
    public int batchForgetLegacy(String tenantId, String userId,
                                  List<String> factIds) {
        MemoryOperationResult result = batchForget(tenantId, userId, factIds);
        return switch (result) {
            case MemoryOperationResult.BatchForgetResult r -> r.count();
            default -> 0;
        };
    }

    // ---- Corrections ----

    @Transactional(readOnly = true)
    public Page<FactCorrection> listCorrections(String tenantId, String userId,
                                                 Pageable pageable) {
        MemoryOperationPolicy.PolicyDecision viewPolicy =
                operationPolicy.checkListView(tenantId);
        if (!viewPolicy.allowed()) {
            return Page.empty();
        }

        pageable = capPageSize(pageable);

        // Filter corrections to project-accessible facts before pagination,
        // including corrections for forgotten predecessors.
        List<String> accessibleProjectIds =
                resolveAccessibleProjectIdsIncludingForgotten(tenantId, userId);
        return correctionRepository.findAccessibleCorrections(
                tenantId, userId, accessibleProjectIds, pageable);
    }

    @Transactional(readOnly = true)
    public List<FactCorrection> listCorrectionsForFact(String tenantId, String userId,
                                                        String factId) {
        MemoryOperationPolicy.PolicyDecision viewPolicy =
                operationPolicy.checkListView(tenantId);
        if (!viewPolicy.allowed()) {
            return List.of();
        }

        // Verify the target fact exists and is project-accessible.
        // Forgotten predecessors are included — corrections remain
        // visible after the original fact is forgotten.
        Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (fact.isEmpty()) {
            return List.of();
        }
        if (fact.get().getProjectId() != null
                && !projectAccessPolicy.canAccess(tenantId, userId,
                        fact.get().getProjectId())) {
            return List.of();
        }

        return correctionRepository
                .findAllByOriginalFactIdAndTenantIdAndUserId(
                        factId, tenantId, userId, PageRequest.of(0, 200));
    }

    // ---- Internal ----

    private MemoryOperationResult handleRelation(StoreFactCommand.ToolRemember command,
                                                  int maxFacts) {
        return switch (command.relation()) {
            case INDEPENDENT -> {
                // Exact deduplication applies regardless of relation
                List<UserFact> duplicates = repository.findActiveByContentAndScope(
                        command.tenantId(), command.userId(),
                        command.content(), command.projectId());
                if (!duplicates.isEmpty()) {
                    yield new MemoryOperationResult.NoChange(duplicates.getFirst());
                }
                long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(
                        command.tenantId(), command.userId());
                if (activeCount >= maxFacts) {
                    yield new MemoryOperationResult.QuotaExceeded(activeCount, maxFacts);
                }
                yield createFact(command);
            }
            case EQUIVALENT -> {
                // Check for existing match
                List<UserFact> matches = repository.findActiveByContentAndScope(
                        command.tenantId(), command.userId(),
                        command.content(), command.projectId());
                if (!matches.isEmpty()) {
                    yield new MemoryOperationResult.NoChange(matches.getFirst());
                }
                // No match for equivalence — conservative skip
                yield new MemoryOperationResult.ConservativeSkip();
            }
            case SUPERSEDES -> {
                // Find the target fact by content match
                if (command.relationTarget() == null || command.relationTarget().isBlank()) {
                    yield new MemoryOperationResult.InvalidInput(
                            "supersession_target_required");
                }

                // Operation-id dedup: return canonical outcome on replay
                if (command.operationId() != null) {
                    Optional<MemoryOperationLedger.CanonicalOutcome> canonical =
                            operationLedger.findOutcome(command.operationId(),
                                    command.tenantId(), command.userId());
                    if (canonical.isPresent()) {
                        String replayHash = computeStorePayloadHash(command);
                        yield replayCanonicalOutcome(canonical.get(),
                                command.tenantId(), command.userId(), replayHash);
                    }
                }

                List<UserFact> targets = repository.findActiveByContentAndScope(
                        command.tenantId(), command.userId(),
                        command.relationTarget(), command.projectId());
                if (targets.isEmpty()) {
                    yield new MemoryOperationResult.NotFound();
                }
                UserFact target = targets.getFirst();

                // Protection: reject model correction of user-corrected fact
                if (target.getLastModifiedBy() == ActorType.USER) {
                    yield new MemoryOperationResult.UserCorrectionProtected();
                }

                // Atomic correction: forget predecessor, create successor
                String oldContent = target.getContent();
                forgetSingleFact(target, command.tenantId(), command.userId(),
                        ActorType.ASSISTANT);

                // Dedup: if successor content already exists, link to it
                List<UserFact> existingSuccessor = repository.findActiveByContentAndScope(
                        command.tenantId(), command.userId(),
                        command.content(), command.projectId());
                UserFact successor;
                if (!existingSuccessor.isEmpty()) {
                    successor = existingSuccessor.getFirst();
                } else {
                    // Successor inherits predecessor's origin and scope
                    successor = UserFact.withProvenance(
                            command.tenantId(), command.userId(),
                            command.content(),
                            normalizeCategory(command.category()).category(),
                            command.conversationId(),
                            target.getProjectId() != null ? target.getProjectId()
                                    : command.projectId(),
                            command.confidence(),
                            target.getOriginAuthor(),
                            ExtractionMethod.CORRECTION,
                            ActorType.ASSISTANT,
                            command.conversationId(),
                            command.sourceMessageId(),
                            command.sourceMessageRevision());
                    successor.setOperationId(command.operationId());
                    repository.save(successor);
                }

                correctionRepository.save(new FactCorrection(
                        command.tenantId(), command.userId(),
                        target.getId(), successor.getId(),
                        oldContent, command.content()));

                String supersessionHash = computeStorePayloadHash(command);
                operationLedger.recordOutcome(command.operationId(),
                        command.tenantId(), command.userId(),
                        MemoryOperationLedger.OutcomeType.SUPERSEDED,
                        successor.getId(), target.getId(), supersessionHash);

                scheduleVectorIndex(successor);

                auditService.record(
                        AuditEntry.builder(command.tenantId(),
                                        AuditAction.FACT_CORRECTED,
                                        AuditResourceType.USER_FACT)
                                .actorId(command.userId())
                                .resourceId(successor.getId())
                                .build());

                yield new MemoryOperationResult.Superseded(successor, target.getId());
            }
        };
    }

    private MemoryOperationResult createFact(StoreFactCommand command) {
        NormalizationResult norm = normalizeCategory(command.category());

        String conversationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.conversationId() : null;
        String sourceConversationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.conversationId() : null;
        String sourceMessageId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.sourceMessageId() : null;
        Integer sourceMessageRevision = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.sourceMessageRevision() : null;
        String operationId = command instanceof StoreFactCommand.ToolRemember tool
                ? tool.operationId() : null;

        UserFact fact = UserFact.withProvenance(
                command.tenantId(), command.userId(),
                command.content(), norm.category(),
                conversationId, command.projectId(),
                command.confidence(),
                command.originAuthor(), command.extractionMethod(),
                command.extractionMethod() == ExtractionMethod.USER_DIRECT
                        ? ActorType.USER : ActorType.ASSISTANT,
                sourceConversationId, sourceMessageId, sourceMessageRevision);
        fact.setOperationId(operationId);

        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }

        repository.save(fact);

        String payloadHash = command instanceof StoreFactCommand.ToolRemember tool
                ? computeStorePayloadHash(tool) : null;
        operationLedger.recordOutcome(operationId,
                command.tenantId(), command.userId(),
                MemoryOperationLedger.OutcomeType.STORED,
                fact.getId(), null, payloadHash);

        scheduleVectorIndex(fact);

        auditService.record(
                AuditEntry.builder(command.tenantId(),
                                AuditAction.FACT_STORED, AuditResourceType.USER_FACT)
                        .actorId(command.userId())
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    private void forgetSingleFact(UserFact fact, String tenantId,
                                   String userId, ActorType actor) {
        fact.setForgotten(true);
        fact.setForgottenAt(Instant.now());
        fact.setForgottenBy(actor);
        fact.incrementVersion();
        repository.save(fact);

        vectorService.removeFact(fact.getId());

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_FORGOTTEN,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());
    }

    private void scheduleVectorIndex(UserFact fact) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            vectorService.indexFact(fact);
                        }
                    });
        } else {
            vectorService.indexFact(fact);
        }
    }

    private void scheduleVectorBatchIndex(List<UserFact> facts) {
        if (facts.isEmpty()) {
            return;
        }
        List<UserFact> snapshot = List.copyOf(facts);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            vectorService.indexFactsBatch(snapshot);
                        }
                    });
        } else {
            vectorService.indexFactsBatch(snapshot);
        }
    }

    private MemoryOperationResult validateStoreInput(StoreFactCommand command) {
        if (command.content() == null || command.content().isBlank()) {
            return new MemoryOperationResult.InvalidInput("content_required");
        }
        if (command.content().length() > MAX_CONTENT_LENGTH) {
            return new MemoryOperationResult.InvalidInput("content_too_long");
        }
        return null;
    }

    private static final Pageable FACT_LIMIT = PageRequest.of(0, MAX_FACTS_PER_USER);

    private List<UserFact> loadVisibleFacts(String tenantId, String userId,
                                             String projectId) {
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

    private Set<String> resolveAccessibleFactIds(String tenantId, String userId) {
        Specification<UserFact> spec = UserFactSpecifications.base(tenantId, userId)
                .and(UserFactSpecifications.accessibleProjects(
                        resolveAccessibleProjectIds(tenantId, userId)));
        return repository.findAll(spec).stream()
                .map(UserFact::getId)
                .collect(Collectors.toCollection(HashSet::new));
    }

    private List<String> resolveAccessibleProjectIds(String tenantId, String userId) {
        List<String> projectIds = repository.findDistinctProjectIds(tenantId, userId);
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return projectIds.stream()
                .filter(pid -> projectAccessPolicy.canAccess(tenantId, userId, pid))
                .toList();
    }

    /**
     * Accessible project IDs including forgotten facts, for correction
     * history that must surface corrections of forgotten predecessors.
     */
    private List<String> resolveAccessibleProjectIdsIncludingForgotten(
            String tenantId, String userId) {
        List<String> projectIds = repository.findDistinctProjectIdsIncludingForgotten(
                tenantId, userId);
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return projectIds.stream()
                .filter(pid -> projectAccessPolicy.canAccess(tenantId, userId, pid))
                .toList();
    }

    /**
     * Policy gate for store operations. Tool-dispatched commands require
     * active auto-extraction policy; direct user input requires active
     * manual-create policy.
     */
    private MemoryOperationResult checkStorePolicy(StoreFactCommand command) {
        if (command instanceof StoreFactCommand.ToolRemember tool) {
            MemoryOperationPolicy.PolicyDecision decision =
                    operationPolicy.checkAutoExtraction(
                            tool.tenantId(), tool.conversationId());
            if (!decision.allowed()) {
                return new MemoryOperationResult.PolicyDenied(decision.reason());
            }
        } else {
            MemoryOperationPolicy.PolicyDecision decision =
                    operationPolicy.checkManualCreate(command.tenantId());
            if (!decision.allowed()) {
                return new MemoryOperationResult.PolicyDenied(decision.reason());
            }
        }
        return null;
    }

    private List<UserFact> filterAccessible(List<UserFact> facts,
                                             String tenantId, String userId) {
        return facts.stream()
                .filter(f -> f.getProjectId() == null
                        || projectAccessPolicy.canAccess(tenantId, userId, f.getProjectId()))
                .toList();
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

    private static String computeStorePayloadHash(StoreFactCommand.ToolRemember command) {
        return MemoryOperationLedger.computePayloadHash(
                command.tenantId(), command.userId(),
                command.content(), command.category(),
                command.projectId(),
                command.relation() != null ? command.relation().name() : null,
                command.relationTarget());
    }

    /**
     * Reconstructs the original MemoryOperationResult from a stored
     * canonical outcome. Falls back to NoChange if the referenced
     * fact no longer exists (e.g. purged after retention).
     * Rejects replay when payload hash does not match the recorded
     * outcome — prevents silent replay of colliding operation IDs.
     */
    private MemoryOperationResult replayCanonicalOutcome(
            MemoryOperationLedger.CanonicalOutcome outcome,
            String tenantId, String userId, String currentPayloadHash) {
        if (outcome.payloadHash() != null && currentPayloadHash != null
                && !outcome.payloadHash().equals(currentPayloadHash)) {
            return new MemoryOperationResult.InvalidInput(
                    "operation_payload_mismatch");
        }
        return switch (outcome.outcomeType()) {
            case STORED -> {
                if (outcome.factId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            outcome.factId(), tenantId, userId);
                    if (fact.isPresent()) {
                        yield new MemoryOperationResult.Stored(fact.get());
                    }
                }
                yield new MemoryOperationResult.NoChange();
            }
            case SUPERSEDED -> {
                if (outcome.factId() != null) {
                    Optional<UserFact> successor = repository.findByIdAndTenantIdAndUserId(
                            outcome.factId(), tenantId, userId);
                    if (successor.isPresent()) {
                        yield new MemoryOperationResult.Superseded(
                                successor.get(),
                                outcome.predecessorId());
                    }
                }
                yield new MemoryOperationResult.NoChange();
            }
            case FORGOTTEN -> new MemoryOperationResult.Forgotten(0);
            case NO_CHANGE -> new MemoryOperationResult.NoChange();
        };
    }
}
