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
import org.springframework.data.domain.Sort;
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
    private final MemoryRecallRanker recallRanker;
    private final MemoryCandidates candidates;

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
        this(repository, correctionRepository, auditService, advisoryLockService, configResolver,
                projectAccessPolicy, operationPolicy, groundingService, operationLedger, vectorService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PersonalMemoryService(UserFactRepository repository,
                                 FactCorrectionRepository correctionRepository,
                                 AuditService auditService,
                                 AdvisoryLockService advisoryLockService,
                                 MemoryModuleConfigResolver configResolver,
                                 ProjectAccessPolicy projectAccessPolicy,
                                 MemoryOperationPolicy operationPolicy,
                                 MemoryGroundingService groundingService,
                                 MemoryOperationLedger operationLedger,
                                 MemoryVectorService vectorService, MemoryCandidates candidates) {
        this.candidates = candidates;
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
        this.recallRanker = new MemoryRecallRanker(vectorService);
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
        return storeFact(command, null);
    }

    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command, MemoryReference reference) {
        return storeFact(command, reference, Map.of());
    }

    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command, MemoryReference reference,
                                           Map<String, Integer> dispatched) {
        if (reference != null && (!(command instanceof StoreFactCommand.ToolRemember tool)
                || (tool.relation() != FactRelation.SUPERSEDES && tool.relation() != FactRelation.EQUIVALENT)
                || !reference.inScope(tool.tenantId(), tool.userId(), tool.conversationId(), tool.projectId())
                || !java.util.Objects.equals(reference.factProject(), tool.projectId())
                || !operationPolicy.checkToolRecall(tool.tenantId(), tool.conversationId()).allowed())) {
            return new MemoryOperationResult.PolicyDenied("Reference unavailable in this scope");
        }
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
            if (recheck.prohibitsStorage()) {
                return new MemoryOperationResult.PolicyDenied("User declined memory storage");
            }
            if (tool.originAuthor() == OriginAuthor.USER && recheck.attribution(tool.content()) != OriginAuthor.USER) {
                command = tool.asInference();
            }
        }

        MemoryModuleConfig config = configResolver.resolve();
        int maxFacts = config.maxFactsPerUser();

        // Handle relation-based operations
        if (command instanceof StoreFactCommand.ToolRemember tool && tool.relation() != null) {
            if (tool.relation() != FactRelation.INDEPENDENT && reference == null) {
                String text = tool.relationTarget();
                if (text == null || text.isBlank()) {
                    return tool.relation() == FactRelation.EQUIVALENT
                            ? new MemoryOperationResult.ConservativeSkip()
                            : new MemoryOperationResult.InvalidInput("supersession_target_required");
                }
                if (!dispatched.isEmpty() && operationPolicy.checkAutoRecall(tool.tenantId(), tool.conversationId()).allowed()) {
                    var eligible = repository.findActiveByContentAndScope(tool.tenantId(), tool.userId(), text, tool.projectId())
                            .stream().filter(f -> Integer.valueOf(f.getVersion()).equals(dispatched.get(f.getId())))
                            .filter(f -> text.equals(f.getContent())).toList();
                    if (eligible.size() == 1) {
                        var f = eligible.getFirst();
                        reference = new MemoryReference(tool.tenantId(), tool.userId(), tool.conversationId(),
                                tool.projectId(), f.getId(), f.getVersion(), f.getProjectId());
                    }
                }
                if (reference == null) return new MemoryOperationResult.NotFound();
            }
            return handleRelation(tool, maxFacts, reference);
        }

        // Deduplication: check for content-identical active facts in the same scope
        List<UserFact> duplicates = repository.findActiveByContentAndScope(
                command.tenantId(), command.userId(),
                command.content(), command.projectId());
        if (command instanceof StoreFactCommand.UserDirect direct) {
            var key = new ActiveFactKey(direct.projectId(), direct.content(), direct.singleValueKey());
            duplicates = duplicates.stream().filter(f -> java.util.Objects.equals(
                    f.getSingleValueKey(), key.singleValueKey())).toList();
        }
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
        if (command instanceof StoreFactCommand.UserDirect direct) {
            fact.setSingleValueKey(direct.singleValueKey());
            fact.setPersistentPreference(direct.persistentPreference());
        }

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
        return forgetByDescription(tenantId, userId, projectId, description, operationId, conversationId, null, Map.of());
    }

    private List<UserFact> currentTarget(MemoryReference reference) {
        var targets = repository.findByIdAndTenantIdAndUserId(reference.id(), reference.tenant(), reference.user())
                .filter(reference::matches).stream().toList();
        return MemoryConflictResolver.currentValues(repository, reference.tenant(), reference.user(), reference.project(), targets);
    }

    @Transactional
    public MemoryOperationResult forgetByDescription(String tenantId, String userId, String projectId,
                                                      String description, String operationId,
                                                      String conversationId, MemoryReference reference, Map<String, Integer> dispatched) {
        if (reference != null && (operationId == null
                || !reference.inScope(tenantId, userId, conversationId, projectId)
                || !operationPolicy.checkToolRecall(tenantId, conversationId).allowed()
                || projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId))) {
            return new MemoryOperationResult.PolicyDenied("Reference unavailable in this scope");
        }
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

        if (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return new MemoryOperationResult.PolicyDenied("Project unavailable");
        }
        List<UserFact> matches;
        if (reference != null) {
            matches = currentTarget(reference);
        } else {
            if (description.strip().regionMatches(true, 0, "mem:", 0, 4)) return new MemoryOperationResult.NotFound();
            var keywords = MemoryTerms.words(description);
            if (keywords.isEmpty()) return new MemoryOperationResult.NoMatches();
            matches = candidates != null && candidates.available()
                    ? candidates.deletionCandidates(tenantId, userId, projectId, description)
                    : filterAccessible(loadVisibleFacts(tenantId, userId, projectId), tenantId, userId).stream()
                            .filter(f -> MemoryTerms.words(f.getContent()).containsAll(keywords)).limit(2).toList();
        }

        if (matches.isEmpty()) {
            if (reference != null) return new MemoryOperationResult.NotFound();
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

        UserFact fact = matches.getFirst();
        if (reference == null && !MemoryConflictResolver.normalize(description)
                .equals(MemoryConflictResolver.normalize(fact.getContent()))) {
            return new MemoryOperationResult.NeedsClarification(List.of());
        }
        if (operationId != null && reference == null) {
            // Text copied from an exploratory result is not a mutation capability.
            if (!Integer.valueOf(fact.getVersion()).equals(dispatched.get(fact.getId()))
                    || !operationPolicy.checkAutoRecall(tenantId, conversationId).allowed()
                    || MemoryConflictResolver.currentValues(repository, tenantId, userId, projectId, matches).isEmpty()) {
                return new MemoryOperationResult.NeedsClarification(List.of());
            }
        }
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
        return updateFact(tenantId, userId, factId, content, category, expectedVersion, null, null);
    }

    @Transactional
    public MemoryOperationResult updateFact(String tenantId, String userId, String factId,
                                            String content, String category, Integer expectedVersion,
                                            Boolean persistent, String key) {
        if ((persistent != null || key != null) && expectedVersion == null)
            return new MemoryOperationResult.InvalidInput("version_required");
        if (key != null && key.length() > 96) return new MemoryOperationResult.InvalidInput("invalid_key");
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

        boolean changed = !oldContent.equals(content) || !fact.getCategory().equals(norm.category());
        boolean preference = persistent == null ? fact.isPersistentPreference() : persistent;
        String nextKey = key == null ? fact.getSingleValueKey() : key.isBlank() ? null : key.strip();
        if (!changed && preference == fact.isPersistentPreference()
                && java.util.Objects.equals(nextKey, fact.getSingleValueKey())) {
            return new MemoryOperationResult.NoChange(fact);
        }

        fact.setContent(content);
        fact.setCategory(norm.category());
        if (norm.metadata() != null) {
            fact.setMetadata(norm.metadata());
        }
        fact.setPersistentPreference(preference);
        fact.setSingleValueKey(nextKey);
        // Changing the inclusion policy alone does not confirm an inferred claim.
        if (changed) {
            fact.setLastModifiedBy(ActorType.USER);
            fact.setSource("user_corrected");
        }
        fact.incrementVersion();
        repository.save(fact);

        // An index entry is bound to the whole fact revision.
        scheduleVectorIndex(fact);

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
        return retrieveWithTopic(tenantId, userId, projectId, query, topK, conversationId, "");
    }

    public List<UserFact> persistentPreferences(String tenant, String user, String project, String chat, int limit) {
        if (limit <= 0 || !operationPolicy.checkAutoRecall(tenant, chat).allowed()) return List.of();
        String scope = project != null && projectAccessPolicy.canAccess(tenant, user, project) ? project : null;
        var selected = repository.findPreferences(tenant, user, scope,
                PageRequest.of(0, MemoryRecallRanker.candidateLimit(limit)));
        return MemoryConflictResolver.currentValues(repository, tenant, user, scope, selected)
                .stream().limit(limit).toList();
    }

    public List<UserFact> retrieveWithTopic(String tenantId, String userId, String projectId, String query,
                                             int topK, String conversationId, String topic) {
        return retrieve(tenantId, userId, projectId, query, topK, conversationId, topic, RecallPolicy.Purpose.AUTOMATIC, "").facts();
    }

    public RecallResult search(String tenant, String user, String project, String query, String chat) {
        return search(tenant, user, project, query, chat, "");
    }

    public RecallResult search(String tenant, String user, String project, String query, String chat,
                               String clarification) {
        if (query == null || query.isBlank()) return RecallResult.empty(RecallResult.Status.NO_MATCH);
        // Limit excerpts per tool result independently of automatic context depth.
        return retrieve(tenant, user, project, query, 5, chat, "", RecallPolicy.Purpose.SEARCH, clarification);
    }

    private RecallResult retrieve(String tenantId, String userId, String projectId, String query,
                                    int topK, String conversationId, String topic, RecallPolicy.Purpose purpose, String clarification) {
        var decision = switch (purpose) {
            case AUTOMATIC -> operationPolicy.checkAutoRecall(tenantId, conversationId);
            case SEARCH -> operationPolicy.checkToolRecall(tenantId, conversationId);
        };
        if (!decision.allowed()) return RecallResult.empty(RecallResult.Status.UNAVAILABLE);
        var config = decision.configOr(configResolver::resolve);
        if (!config.enabled()) return RecallResult.empty(RecallResult.Status.UNAVAILABLE);
        var policy = new RecallPolicy(purpose, config.minRelevanceScore(), clarification);
        if (topK <= 0) return RecallResult.empty(RecallResult.Status.NO_MATCH);
        if (query != null && !query.isBlank() && candidates != null && candidates.available()) {
            var terms = new MemoryTerms.Query(query, topic).candidates();
            if (terms.isEmpty()) return RecallResult.empty(RecallResult.Status.NO_MATCH);
            String authorized = projectId != null && projectAccessPolicy.canAccess(tenantId, userId, projectId)
                    ? projectId : null;
            return candidates.retrieve(tenantId, userId, authorized, query, terms, topK,
                    policy, vectorService, topic);
        }
        List<UserFact> visible = filterAccessible(
                loadVisibleFacts(tenantId, userId, projectId), tenantId, userId);
        return recallRanker.evaluate(tenantId, visible, projectId, query, topK, policy, topic);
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

        var orders = pageable.getSort().stream()
                .filter(order -> Set.of("createdAt", "updatedAt", "content", "category").contains(order.getProperty()))
                .toList();
        Sort sort = orders.isEmpty() ? Sort.by("createdAt").descending() : Sort.by(orders);
        pageable = PageRequest.of(pageable.getPageNumber(), capPageSize(pageable).getPageSize(),
                sort.and(Sort.by("id")));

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
        List<UserFact> accessibleFacts = repository.findAll(spec, Sort.by("createdAt", "id").descending());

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
        var projectAccess = accessibleProjects(tenantId, userId, request.facts().stream()
                .filter(java.util.Objects::nonNull).map(MemoryExportEntry::projectId)
                .filter(java.util.Objects::nonNull).distinct().toList());
        int duplicates = 0;
        int unavailable = 0;
        int overQuota = 0;
        int failed = 0;
        List<UserFact> importedFacts = new ArrayList<>();

        for (MemoryExportEntry entry : request.facts()) {
            if (entry == null || entry.content() == null || entry.content().isBlank()
                    || entry.content().length() > MAX_CONTENT_LENGTH
                    || (entry.singleValueKey() != null && entry.singleValueKey().length() > 96)
                    || (entry.conversationId() != null && entry.conversationId().length() > 255)) {
                failed++;
                continue;
            }
            if (active.size() + importedFacts.size() >= maxFacts) {
                overQuota++;
                continue;
            }
            if (entry.projectId() != null && !projectAccess.contains(entry.projectId())) {
                unavailable++;
                continue;
            }
            if (!seen.add(new ActiveFactKey(entry.projectId(), entry.content(), entry.singleValueKey()))) {
                duplicates++;
                continue;
            }

            NormalizationResult norm = normalizeCategory(entry.category());
            UserFact fact = UserFact.withProvenance(
                    tenantId, userId, entry.content().strip(), norm.category(),
                    entry.conversationId(), entry.projectId(), null,
                    OriginAuthor.UNKNOWN, ExtractionMethod.IMPORT,
                    ActorType.IMPORT, null, null, null);
            fact.setSingleValueKey(entry.singleValueKey());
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
                                                  int maxFacts, MemoryReference reference) {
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
                var targets = currentTarget(reference);
                if (targets.isEmpty()) yield new MemoryOperationResult.NotFound();
                yield new MemoryOperationResult.NoChange(targets.getFirst());
            }
            case SUPERSEDES -> {
                List<UserFact> targets = currentTarget(reference);
                if (targets.size() > 1) yield new MemoryOperationResult.ConservativeSkip();
                if (targets.isEmpty()) {
                    yield new MemoryOperationResult.NotFound();
                }
                UserFact target = targets.getFirst();

                // Protection: reject model correction of user-corrected fact
                if (target.isPersistentPreference() || target.getLastModifiedBy() == ActorType.USER) {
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
                existingSuccessor = existingSuccessor.stream().filter(f -> java.util.Objects.equals(
                        f.getSingleValueKey(), target.getSingleValueKey())).toList();
                UserFact successor;
                if (!existingSuccessor.isEmpty()) {
                    successor = existingSuccessor.getFirst();
                } else {
                    // The correction has new evidence and retains the target scope.
                    successor = UserFact.withProvenance(
                            command.tenantId(), command.userId(),
                            command.content(),
                            normalizeCategory(command.category()).category(),
                            command.conversationId(),
                            target.getProjectId() != null ? target.getProjectId()
                                    : command.projectId(),
                            command.confidence(),
                            command.originAuthor(),
                            ExtractionMethod.CORRECTION,
                            ActorType.ASSISTANT,
                            command.conversationId(),
                            command.sourceMessageId(),
                            command.sourceMessageRevision());
                    successor.setSingleValueKey(target.getSingleValueKey());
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
        scheduleVectorBatchIndex(List.of(fact));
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
                            vectorService.schedule(snapshot);
                        }
                    });
        } else {
            vectorService.schedule(snapshot);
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

    private static final Pageable ALL_CANDIDATES = Pageable.unpaged(Sort.by("id"));

    private List<UserFact> loadVisibleFacts(String tenantId, String userId,
                                             String projectId) {
        List<UserFact> globalFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdIsNullAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, ALL_CANDIDATES);
        if (projectId == null) {
            return globalFacts;
        }
        List<UserFact> projectFacts = repository
                .findAllByTenantIdAndUserIdAndProjectIdAndForgottenFalseOrderByCreatedAtDesc(
                        tenantId, userId, projectId, ALL_CANDIDATES);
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
        return List.copyOf(accessibleProjects(tenantId, userId, projectIds));
    }

    /**
     * Accessible project IDs including forgotten facts, for correction
     * history that must surface corrections of forgotten predecessors.
     */
    private List<String> resolveAccessibleProjectIdsIncludingForgotten(
            String tenantId, String userId) {
        List<String> projectIds = repository.findDistinctProjectIdsIncludingForgotten(
                tenantId, userId);
        return List.copyOf(accessibleProjects(tenantId, userId, projectIds));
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
        var allowed = accessibleProjects(tenantId, userId, facts.stream()
                .map(UserFact::getProjectId).filter(java.util.Objects::nonNull).distinct().toList());
        return facts.stream().filter(f -> f.getProjectId() == null || allowed.contains(f.getProjectId()))
                .toList();
    }

    private Set<String> accessibleProjects(String tenantId, String userId, List<String> ids) {
        if (ids.isEmpty()) return Set.of();
        if (ids.size() == 1) {
            String id = ids.getFirst();
            return projectAccessPolicy.canAccess(tenantId, userId, id) ? Set.of(id) : Set.of();
        }
        var grants = ids.stream().map(id -> new ProjectAccessPolicy.ProjectGrant(id, userId)).toList();
        return projectAccessPolicy.filterAccessible(tenantId, grants).stream()
                .map(ProjectAccessPolicy.ProjectGrant::projectId).collect(Collectors.toSet());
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

    public record UnavailableFact(String id, int version, java.time.Instant createdAt) {}

    @Transactional(readOnly = true)
    public Page<UnavailableFact> unavailable(String tenant, String user, Pageable page) {
        var visible = UserFactSpecifications.accessibleProjects(resolveAccessibleProjectIds(tenant, user));
        var owned = UserFactSpecifications.base(tenant, user).and(Specification.not(visible));
        var fixed = PageRequest.of(page.getPageNumber(), capPageSize(page).getPageSize(),
                Sort.by("createdAt", "id").descending());
        return repository.findAll(owned, fixed).map(f -> new UnavailableFact(f.getId(), f.getVersion(), f.getCreatedAt()));
    }
}
