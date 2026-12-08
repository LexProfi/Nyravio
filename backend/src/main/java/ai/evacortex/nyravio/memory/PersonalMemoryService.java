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
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.TreeMap;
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
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class PersonalMemoryService {

    private static final Logger log = LoggerFactory.getLogger(PersonalMemoryService.class);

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
    private final MessageRepository messageRepository;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final MemoryModuleConfigResolver configResolver;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final MemoryOperationPolicy operationPolicy;
    private final MemoryOperationLedger operationLedger;
    private final MemoryOperationTokenService tokenService;
    private final MemoryDeduplicationService deduplicationService;
    private final MemoryVectorService vectorService;
    private final ObjectMapper objectMapper;
    private final ImportPreviewCache importPreviewCache;

    public PersonalMemoryService(UserFactRepository repository,
                                 FactCorrectionRepository correctionRepository,
                                 MessageRepository messageRepository,
                                 AuditService auditService,
                                 AdvisoryLockService advisoryLockService,
                                 MemoryModuleConfigResolver configResolver,
                                 ProjectAccessPolicy projectAccessPolicy,
                                 MemoryOperationPolicy operationPolicy,
                                 MemoryOperationLedger operationLedger,
                                 MemoryOperationTokenService tokenService,
                                 MemoryDeduplicationService deduplicationService,
                                 MemoryVectorService vectorService,
                                 ObjectMapper objectMapper,
                                 ImportPreviewCache importPreviewCache) {
        this.repository = repository;
        this.correctionRepository = correctionRepository;
        this.messageRepository = messageRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.configResolver = configResolver;
        this.projectAccessPolicy = projectAccessPolicy;
        this.operationPolicy = operationPolicy;
        this.operationLedger = operationLedger;
        this.tokenService = tokenService;
        this.deduplicationService = deduplicationService;
        this.vectorService = vectorService;
        this.objectMapper = objectMapper;
        this.importPreviewCache = importPreviewCache;
    }

    /**
     * No-token overload. Only valid for tool-dispatched callers (ToolRemember).
     * UserDirect callers must supply an operation token.
     */
    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command) {
        if (command instanceof StoreFactCommand.UserDirect) {
            return new MemoryOperationResult.InvalidInput(
                    "operationToken", "required for user-direct operations");
        }
        return storeFact(command, null);
    }

    @Transactional
    public MemoryOperationResult storeFact(StoreFactCommand command,
                                            String operationToken) {
        Objects.requireNonNull(command, "command");

        // Management API identity for user-direct creates.
        VerifiedOperationIdentity mgmtIdentity = null;
        if (command instanceof StoreFactCommand.UserDirect) {
            String canonical = canonicalizeStorePayload(
                    command.content(), command.category(),
                    command.projectId(), command.relation(),
                    command.sourceMessageRevision());
            IdentityAdmission admission = resolveManagementIdentity(
                    operationToken, command.tenantId(), command.userId(),
                    "CREATE", canonical);
            switch (admission) {
                case IdentityAdmission.Denied d -> { return d.error(); }
                case IdentityAdmission.Admitted a -> mgmtIdentity = a.identity();
            }
            Optional<MemoryOperationResult> prior =
                    checkPriorOutcome(
                            mgmtIdentity, command.tenantId(), command.userId());
            if (prior.isPresent()) {
                return prior.get();
            }
        }

        // Tool-dispatched: require toolCallId for ToolRemember.
        if (command instanceof StoreFactCommand.ToolRemember tr
                && (tr.toolCallId() == null || tr.toolCallId().isBlank())) {
            return new MemoryOperationResult.InvalidInput(
                    "toolCallId", "required for tool operations");
        }

        MemoryOperationPolicy.PolicyResult policyResult = switch (command) {
            case StoreFactCommand.ToolRemember tr ->
                    operationPolicy.checkAutoExtraction(tr.tenantId(), tr.conversationId());
            case StoreFactCommand.UserDirect ud ->
                    operationPolicy.checkManualCreate(ud.tenantId());
        };
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        MemoryOperationResult result = storeFactV2(
                command.tenantId(), command.userId(), command.content(),
                command.category(), command.conversationId(), command.projectId(),
                command.confidence(), command.originAuthor(),
                command.extractionMethod(), command.sourceReference(),
                command.sourceMessageId(), command.sourceConversationId(),
                command.relation(), command.dispatchedFactIds(),
                command.toolCallId(), command.sourceMessageRevision(),
                command.reservedAt(), command.reservationId(),
                command.identityExpiresAt());

        // Record outcome for management API create operations.
        if (mgmtIdentity != null) {
            String outcomeType = switch (result) {
                case MemoryOperationResult.Stored s -> "STORED";
                case MemoryOperationResult.AlreadyApplied a -> "ALREADY_APPLIED";
                case MemoryOperationResult.QuotaExceeded q -> "QUOTA_EXCEEDED";
                case MemoryOperationResult.Superseded s -> "SUPERSEDED";
                case MemoryOperationResult.ConservativeSkip c -> "CONSERVATIVE_SKIP";
                case MemoryOperationResult.GroundingFailed g -> "GROUNDING_FAILED";
                case MemoryOperationResult.SourceRevisionMismatch m -> "SOURCE_REVISION_MISMATCH";
                case MemoryOperationResult.ResurrectionBlocked r -> "RESURRECTION_BLOCKED";
                case MemoryOperationResult.InvalidInput i -> "REJECTED";
                default -> "STORED";
            };
            String factId = switch (result) {
                case MemoryOperationResult.Stored s -> s.fact().getId();
                case MemoryOperationResult.AlreadyApplied a ->
                        a.existing() != null ? a.existing().getId() : null;
                case MemoryOperationResult.Superseded s -> s.successor().getId();
                default -> null;
            };
            recordIdentifiedOutcome(mgmtIdentity, outcomeType, factId,
                    factId != null ? "{\"factId\":\"" + factId + "\"}" : null);
        }

        return result;
    }

    MemoryOperationResult storeFactV2(
            String tenantId, String userId, String content,
            String category, String conversationId, String projectId,
            Double confidence, OriginAuthor originAuthor,
            ExtractionMethod extractionMethod, String sourceReference,
            String sourceMessageId, String sourceConversationId,
            FactRelation relation, List<String> dispatchedFactIds,
            String toolCallId, Integer sourceMessageRevision,
            Instant reservedAt, String reservationId,
            Instant identityExpiresAt) {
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

        // Identity for tool-dispatched operations uses the authoritative
        // reservation id and pre-computed expiry from the execution ledger.
        VerifiedOperationIdentity opId = null;
        if (toolCallId != null && !toolCallId.isBlank()) {
            if (reservedAt == null) {
                return new MemoryOperationResult.InvalidInput(
                        "reservedAt", "required for tool operations");
            }
            if (reservationId == null || reservationId.isBlank()) {
                return new MemoryOperationResult.InvalidInput(
                        "reservationId", "required for tool operations");
            }
            if (identityExpiresAt == null) {
                return new MemoryOperationResult.InvalidInput(
                        "identityExpiresAt", "required for tool operations");
            }
            String canonical = canonicalizeStorePayload(
                    content, category, projectId, relation, sourceMessageRevision);
            VerifiedOperationIdentity identity = buildToolIdentity(
                    tenantId, userId, "REMEMBER", reservationId,
                    reservedAt, identityExpiresAt, canonical);
            IdentityAdmission admission = admitIdentity(identity);
            switch (admission) {
                case IdentityAdmission.Denied d -> { return d.error(); }
                case IdentityAdmission.Admitted a -> opId = a.identity();
            }
        }
        if (opId != null) {
            Optional<MemoryOperationResult> priorResult =
                    checkPriorOutcome(opId, tenantId, userId);
            if (priorResult.isPresent()) {
                return priorResult.get();
            }
        }

        NormalizationResult norm = normalizeCategory(category);

        advisoryLockService.acquireLock("memory_quota", tenantId, userId);

        if (opId != null) {
            Optional<MemoryOperationResult> postLockPrior =
                    checkPriorOutcome(opId, tenantId, userId);
            if (postLockPrior.isPresent()) {
                return postLockPrior.get();
            }
        }

        if (sourceMessageId != null
                && repository.existsForgottenWithSourceMessageIdInScope(
                        tenantId, userId, sourceMessageId, projectId)) {
            if (opId != null) {
                recordIdentifiedOutcome(opId, "RESURRECTION_BLOCKED", null, null);
            }
            return new MemoryOperationResult.ResurrectionBlocked(null);
        }

        if (sourceMessageId != null && sourceMessageRevision != null) {
            Optional<ChatMessage> sourceOpt =
                    messageRepository.findByIdAndTenantId(sourceMessageId, tenantId);
            if (sourceOpt.isEmpty()) {
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "GROUNDING_FAILED", null, null);
                }
                return new MemoryOperationResult.GroundingFailed(
                        "source message not found at mutation boundary");
            }
            ChatMessage source = sourceOpt.get();
            if (source.getEditCount() != sourceMessageRevision.intValue()) {
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "SOURCE_REVISION_MISMATCH", null, null);
                }
                return new MemoryOperationResult.SourceRevisionMismatch(
                        sourceMessageRevision, source.getEditCount());
            }
            if (source.getRole() == MessageRole.ASSISTANT
                    && originAuthor == OriginAuthor.USER) {
                originAuthor = OriginAuthor.ASSISTANT;
            }
        }

        MemoryDeduplicationService.DedupDecision dedupDecision =
                deduplicationService.evaluate(
                        tenantId, userId, content, norm.category(),
                        projectId, relation,
                        dispatchedFactIds != null ? dispatchedFactIds : List.of());

        boolean requiresQuota = dedupDecision instanceof
                MemoryDeduplicationService.DedupDecision.StoreNew
                || dedupDecision instanceof
                MemoryDeduplicationService.DedupDecision.StoreIndependent;
        if (requiresQuota) {
            int maxFacts = resolveMaxFacts(tenantId);
            long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(
                    tenantId, userId);
            if (activeCount >= maxFacts) {
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "QUOTA_EXCEEDED", null, null);
                }
                return new MemoryOperationResult.QuotaExceeded(
                        (int) activeCount, maxFacts);
            }
        }

        return switch (dedupDecision) {
            case MemoryDeduplicationService.DedupDecision.NoOpDedup noop -> {
                Optional<UserFact> existing = repository.findByIdAndTenantIdAndUserId(
                        noop.existingFactId(), tenantId, userId);
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "ALREADY_APPLIED",
                            existing.map(UserFact::getId).orElse(null), null);
                }
                yield new MemoryOperationResult.AlreadyApplied(existing.orElse(null));
            }
            case MemoryDeduplicationService.DedupDecision.NoOpEquivalence equiv -> {
                Optional<UserFact> existing = repository.findByIdAndTenantIdAndUserId(
                        equiv.existingFactId(), tenantId, userId);
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "ALREADY_APPLIED",
                            existing.map(UserFact::getId).orElse(null), null);
                }
                yield new MemoryOperationResult.AlreadyApplied(existing.orElse(null));
            }
            case MemoryDeduplicationService.DedupDecision.ConservativeSkip skip -> {
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "CONSERVATIVE_SKIP", null, null);
                }
                yield new MemoryOperationResult.ConservativeSkip(skip.reason());
            }
            case MemoryDeduplicationService.DedupDecision.Reject rej -> {
                if (opId != null) {
                    recordIdentifiedOutcome(opId, "REJECTED", null, null);
                }
                yield new MemoryOperationResult.InvalidInput("relation", rej.reason());
            }
            case MemoryDeduplicationService.DedupDecision.Supersede sup -> {
                yield executeSupersession(
                        tenantId, userId, content, norm, conversationId,
                        projectId, confidence, originAuthor, extractionMethod,
                        sourceReference, sourceMessageId, sourceConversationId,
                        sup.predecessorId(), opId, sourceMessageRevision);
            }
            case MemoryDeduplicationService.DedupDecision.StoreNew ignored -> {
                yield executeStore(
                        tenantId, userId, content, norm, conversationId,
                        projectId, confidence, originAuthor, extractionMethod,
                        sourceReference, sourceMessageId, sourceConversationId,
                        opId, sourceMessageRevision);
            }
            case MemoryDeduplicationService.DedupDecision.StoreIndependent ignored -> {
                yield executeStore(
                        tenantId, userId, content, norm, conversationId,
                        projectId, confidence, originAuthor, extractionMethod,
                        sourceReference, sourceMessageId, sourceConversationId,
                        opId, sourceMessageRevision);
            }
        };
    }

    private MemoryOperationResult executeStore(
            String tenantId, String userId, String content,
            NormalizationResult norm, String conversationId, String projectId,
            Double confidence, OriginAuthor originAuthor,
            ExtractionMethod extractionMethod, String sourceReference,
            String sourceMessageId, String sourceConversationId,
            VerifiedOperationIdentity opId,
            Integer sourceMessageRevision) {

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
        if (sourceMessageRevision != null) {
            fact.setSourceMessageRevision(sourceMessageRevision);
        }
        if (opId != null) {
            fact.setOriginOperationId(opId.hash());
        }
        repository.save(fact);
        scheduleVectorIndexAfterCommit(fact);

        if (opId != null) {
            recordIdentifiedOutcome(opId, "STORED", fact.getId(), null);
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_STORED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    private MemoryOperationResult executeSupersession(
            String tenantId, String userId, String content,
            NormalizationResult norm, String conversationId, String projectId,
            Double confidence, OriginAuthor originAuthor,
            ExtractionMethod extractionMethod, String sourceReference,
            String sourceMessageId, String sourceConversationId,
            String predecessorId, VerifiedOperationIdentity opId,
            Integer sourceMessageRevision) {

        Optional<UserFact> predOpt = repository.findByIdAndTenantIdAndUserId(
                predecessorId, tenantId, userId);
        if (predOpt.isEmpty() || predOpt.get().isForgotten()) {
            return new MemoryOperationResult.InvalidInput(
                    "relation", "supersession predecessor no longer active");
        }

        UserFact predecessor = predOpt.get();
        String oldContent = predecessor.getContent();
        predecessor.forget(ActorType.ASSISTANT);
        repository.save(predecessor);
        scheduleVectorRemoveAfterCommit(predecessor.getId());

        UserFact successor = new UserFact(
                tenantId, userId, content, norm.category(),
                conversationId, projectId, confidence);
        if (norm.metadata() != null) {
            successor.setMetadata(norm.metadata());
        }
        successor.setOriginAuthor(originAuthor.toStorageValue());
        successor.setExtractionMethod(ExtractionMethod.CORRECTION.toStorageValue());
        successor.setLastModifiedBy(
                mapExtractionToActor(extractionMethod).toStorageValue());
        successor.setSource(mapToLegacySource(originAuthor, ExtractionMethod.CORRECTION));
        if (sourceReference != null) {
            successor.setExtractionSourceReference(sourceReference);
        }
        if (sourceMessageId != null) {
            successor.setSourceMessageId(sourceMessageId);
        }
        if (sourceConversationId != null) {
            successor.setSourceConversationId(sourceConversationId);
        }
        if (sourceMessageRevision != null) {
            successor.setSourceMessageRevision(sourceMessageRevision);
        }
        if (opId != null) {
            successor.setOriginOperationId(opId.hash());
        }
        repository.save(successor);
        scheduleVectorIndexAfterCommit(successor);

        FactCorrection correction = new FactCorrection(
                tenantId, userId, predecessor.getId(), successor.getId(),
                oldContent, content,
                (int) predecessor.getVersion(), 1,
                ActorType.ASSISTANT.toStorageValue());
        correctionRepository.save(correction);

        if (opId != null) {
            recordIdentifiedOutcome(opId, "SUPERSEDED", successor.getId(), null);
        }

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_CORRECTED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(predecessor.getId())
                        .build());

        return new MemoryOperationResult.Superseded(predecessor, successor);
    }

    @Transactional
    public MemoryOperationResult forgetByDescriptionV2(
            String tenantId, String userId,
            String projectId, String description,
            String toolCallId, String conversationId,
            Instant reservedAt, String reservationId,
            Instant identityExpiresAt) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        if (toolCallId == null || toolCallId.isBlank()) {
            return new MemoryOperationResult.InvalidInput(
                    "toolCallId", "required for tool operations");
        }
        if (reservedAt == null) {
            return new MemoryOperationResult.InvalidInput(
                    "reservedAt", "required for tool operations");
        }
        if (reservationId == null || reservationId.isBlank()) {
            return new MemoryOperationResult.InvalidInput(
                    "reservationId", "required for tool operations");
        }
        if (identityExpiresAt == null) {
            return new MemoryOperationResult.InvalidInput(
                    "identityExpiresAt", "required for tool operations");
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkAutoExtraction(tenantId, conversationId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        String canonical = canonicalizeForgetPayload(description, projectId);
        VerifiedOperationIdentity identity = buildToolIdentity(
                tenantId, userId, "FORGET", reservationId,
                reservedAt, identityExpiresAt, canonical);
        IdentityAdmission admission = admitIdentity(identity);
        VerifiedOperationIdentity opId;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> opId = a.identity();
        }
        Optional<MemoryOperationResult> priorResult =
                checkPriorOutcome(opId, tenantId, userId);
        if (priorResult.isPresent()) {
            return priorResult.get();
        }

        if (projectId != null && !projectId.isBlank()
                && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return new MemoryOperationResult.Unauthorized("no access to project");
        }

        List<UserFact> matches = findMatchesByDescription(
                tenantId, userId, projectId, description);

        if (matches.isEmpty()) {
            recordIdentifiedOutcome(opId, "NO_MATCHES", null, null);
            return new MemoryOperationResult.NoMatches();
        }

        if (matches.size() >= 2) {
            recordIdentifiedOutcome(opId, "NEEDS_CLARIFICATION", null, null);
            return new MemoryOperationResult.NeedsClarification(matches);
        }

        UserFact fact = matches.getFirst();

        if (!isHighConfidenceMatch(description, fact.getContent())) {
            recordIdentifiedOutcome(opId, "NEEDS_CLARIFICATION", null, null);
            return new MemoryOperationResult.NeedsClarification(matches);
        }

        fact.forget(ActorType.ASSISTANT);
        repository.save(fact);
        scheduleVectorRemoveAfterCommit(fact.getId());

        recordIdentifiedOutcome(opId, "FORGOTTEN", fact.getId(), "{\"count\":1}");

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

    @Transactional
    public MemoryOperationResult forgetByIdV2(
            String tenantId, String userId, String factId,
            Long expectedVersion, ActorType actor) {
        return forgetByIdV2(tenantId, userId, factId,
                expectedVersion, actor, null);
    }

    @Transactional
    public MemoryOperationResult forgetByIdV2(
            String tenantId, String userId, String factId,
            Long expectedVersion, ActorType actor,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actor, "actor");
        if (actor != ActorType.USER && actor != ActorType.ASSISTANT) {
            throw new IllegalArgumentException(
                    "Forget actor must be USER or ASSISTANT, got: " + actor);
        }

        String canonical = canonicalizeForgetByIdPayload(factId, expectedVersion);
        IdentityAdmission admission = resolveManagementIdentity(
                operationToken, tenantId, userId, "FORGET_BY_ID", canonical);
        VerifiedOperationIdentity identity;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> identity = a.identity();
        }
        Optional<MemoryOperationResult> prior =
                checkPriorOutcome(identity, tenantId, userId);
        if (prior.isPresent()) {
            return prior.get();
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkManualForget(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        if (actor == ActorType.ASSISTANT) {
            return new MemoryOperationResult.PolicyDenied(
                    "Forgetting by fact ID requires direct user authorization");
        }

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty()) {
            return new MemoryOperationResult.NotFound();
        }
        if (found.get().isForgotten()) {
            return new MemoryOperationResult.AlreadyForgotten(factId);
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

        scheduleVectorRemoveAfterCommit(fact.getId());

        recordIdentifiedOutcome(identity, "FORGOTTEN", fact.getId(),
                "{\"count\":1}");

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
                                             String projectId, String query,
                                             int topK, String conversationId) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkAutoRecall(tenantId, conversationId);
        if (!policyResult.allowed()) {
            return List.of();
        }

        List<UserFact> activeFacts = loadVisibleFacts(tenantId, userId, projectId);

        if (activeFacts.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return activeFacts.subList(0, Math.min(topK, activeFacts.size()));
        }

        MemoryModuleConfig config = configResolver.resolve(tenantId);
        double minScore = config.minRelevanceScore();
        double strongThreshold = minScore * config.fringeRelevanceMultiplier();

        if (vectorService.isAvailable(tenantId)) {
            List<UserFact> vectorResult = retrieveByVector(
                    tenantId, activeFacts, query, topK,
                    minScore, strongThreshold);
            if (!vectorResult.isEmpty()) {
                return vectorResult;
            }
        }

        return retrieveByKeywords(activeFacts, query, topK);
    }

    private List<UserFact> retrieveByVector(String tenantId, List<UserFact> activeFacts,
                                             String query, int topK,
                                             double minScore, double strongThreshold) {
        List<String> factIds = activeFacts.stream()
                .map(UserFact::getId).toList();
        List<MemoryVectorService.ScoredFactId> scored =
                vectorService.findSimilar(tenantId, factIds, query,
                        Math.max(topK * 2, activeFacts.size()));
        if (scored.isEmpty()) {
            return List.of();
        }
        Map<String, UserFact> factMap = new HashMap<>(activeFacts.size());
        for (UserFact f : activeFacts) {
            factMap.put(f.getId(), f);
        }

        List<UserFact> primary = new ArrayList<>();
        List<UserFact> fringe = new ArrayList<>();
        for (MemoryVectorService.ScoredFactId s : scored) {
            if (s.similarity() < minScore) {
                continue;
            }
            UserFact f = factMap.get(s.factId());
            if (f == null) {
                continue;
            }
            if (s.similarity() >= strongThreshold) {
                primary.add(f);
            } else {
                fringe.add(f);
            }
        }

        List<UserFact> result = new ArrayList<>(Math.min(topK, primary.size() + fringe.size()));
        for (UserFact f : primary) {
            if (result.size() >= topK) break;
            result.add(f);
        }
        for (UserFact f : fringe) {
            if (result.size() >= topK) break;
            result.add(f);
        }
        return result;
    }

    private List<UserFact> retrieveByKeywords(List<UserFact> activeFacts,
                                               String query, int topK) {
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
                                             String projectId, List<String> factIds) {
        if (tenantId == null || tenantId.isBlank() || userId == null || userId.isBlank()
                || factIds == null || factIds.isEmpty()) {
            return List.of();
        }
        if (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return List.of();
        }
        return repository.findActiveVisibleByIds(factIds, tenantId, userId, projectId);
    }

    @Transactional(readOnly = true)
    public long countActiveFacts(String tenantId, String userId) {
        return repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
    }

    @Transactional(readOnly = true)
    public Page<UserFact> listFacts(String tenantId, String userId,
                                     String search, String category, Pageable pageable) {
        return listFacts(tenantId, userId, search, category, null, null, pageable);
    }

    /**
     * Extended list with scope and source type filters. All applicable
     * predicates compose together via JPA Specifications, ensuring that
     * combined filters (e.g. GLOBAL + search + category) are applied
     * jointly rather than as mutually exclusive branches.
     *
     * @param scope      null/ALL = all, GLOBAL = projectId IS NULL, PROJECT = projectId IS NOT NULL
     * @param sourceType null = all, otherwise exact match on source column
     */
    @Transactional(readOnly = true)
    public Page<UserFact> listFacts(String tenantId, String userId,
                                     String search, String category,
                                     String scope, String sourceType,
                                     Pageable pageable) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkListView(tenantId);
        if (!policyResult.allowed()) {
            return Page.empty();
        }

        pageable = capPageSize(pageable);
        boolean hasSearch = search != null && !search.isBlank();
        boolean hasCategory = category != null && !category.isBlank();
        boolean hasSource = sourceType != null && !sourceType.isBlank();
        boolean isGlobal = "GLOBAL".equalsIgnoreCase(scope);
        boolean isProject = "PROJECT".equalsIgnoreCase(scope);

        Specification<UserFact> spec = UserFactSpecifications.base(tenantId, userId);

        // Scope filter
        if (isGlobal) {
            spec = spec.and(UserFactSpecifications.globalScope());
        } else if (isProject) {
            spec = spec.and(UserFactSpecifications.projectScope());
        }

        // Authorization: exclude inaccessible projects (not needed for GLOBAL scope)
        if (!isGlobal) {
            Set<String> inaccessible = resolveInaccessibleProjectIds(tenantId, userId);
            if (!inaccessible.isEmpty()) {
                spec = spec.and(UserFactSpecifications.excludeProjects(inaccessible));
            }
        }

        // Content search
        if (hasSearch) {
            spec = spec.and(UserFactSpecifications.contentSearch(search));
        }

        // Category filter
        if (hasCategory) {
            spec = spec.and(UserFactSpecifications.category(category));
        }

        // Source type filter
        if (hasSource) {
            spec = spec.and(UserFactSpecifications.source(sourceType));
        }

        return repository.findAll(spec, pageable);
    }

    @Transactional
    public MemoryOperationResult updateFactV2(
            String tenantId, String userId, String factId,
            String content, String category,
            Long expectedVersion, ActorType actor) {
        return updateFactV2(tenantId, userId, factId, content,
                category, expectedVersion, actor, null);
    }

    @Transactional
    public MemoryOperationResult updateFactV2(
            String tenantId, String userId, String factId,
            String content, String category,
            Long expectedVersion, ActorType actor,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actor, "actor");
        if (actor != ActorType.USER && actor != ActorType.ASSISTANT) {
            throw new IllegalArgumentException(
                    "Update actor must be USER or ASSISTANT, got: " + actor);
        }

        String canonical = canonicalizeUpdatePayload(factId, content, category, expectedVersion);
        IdentityAdmission admission = resolveManagementIdentity(
                operationToken, tenantId, userId, "UPDATE", canonical);
        VerifiedOperationIdentity identity;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> identity = a.identity();
        }
        Optional<MemoryOperationResult> prior =
                checkPriorOutcome(identity, tenantId, userId);
        if (prior.isPresent()) {
            return prior.get();
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkManualEdit(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty()) {
            return new MemoryOperationResult.NotFound();
        }
        if (found.get().isForgotten()) {
            return new MemoryOperationResult.AlreadyForgotten(factId);
        }

        if (found.get().getProjectId() != null
                && !projectAccessPolicy.canAccess(
                        tenantId, userId, found.get().getProjectId())) {
            return new MemoryOperationResult.Unauthorized(
                    "no access to fact's project");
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
            scheduleVectorIndexAfterCommit(fact);

            FactCorrection correction = new FactCorrection(
                    tenantId, userId, fact.getId(), null,
                    oldContent, content,
                    oldContentVersion, fact.getContentVersion(),
                    actor.toStorageValue());
            correctionRepository.save(correction);

            recordIdentifiedOutcome(identity, "CORRECTED", fact.getId(),
                    "{\"factId\":\"" + fact.getId() + "\"}");

            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_CORRECTED,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .resourceId(fact.getId())
                            .build());

            return new MemoryOperationResult.Corrected(fact, correction);
        }

        recordIdentifiedOutcome(identity, "STORED", fact.getId(),
                "{\"factId\":\"" + fact.getId() + "\"}");

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_UPDATED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.Stored(fact);
    }

    /**
     * Changes a fact's scope (global ↔ project). Increments version and sets
     * lastModifiedBy to USER per spec §3.10.
     */
    @Transactional
    public MemoryOperationResult changeScopeV2(
            String tenantId, String userId, String factId,
            String newProjectId, Long expectedVersion) {
        return changeScopeV2(tenantId, userId, factId,
                newProjectId, expectedVersion, null);
    }

    @Transactional
    public MemoryOperationResult changeScopeV2(
            String tenantId, String userId, String factId,
            String newProjectId, Long expectedVersion,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        String canonical = canonicalizeScopeChangePayload(factId, newProjectId, expectedVersion);
        IdentityAdmission admission = resolveManagementIdentity(
                operationToken, tenantId, userId, "SCOPE_CHANGE", canonical);
        VerifiedOperationIdentity identity;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> identity = a.identity();
        }
        Optional<MemoryOperationResult> prior =
                checkPriorOutcome(identity, tenantId, userId);
        if (prior.isPresent()) {
            return prior.get();
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkManualEdit(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        Optional<UserFact> found = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (found.isEmpty()) {
            return new MemoryOperationResult.NotFound();
        }
        UserFact fact = found.get();
        if (fact.isForgotten()) {
            return new MemoryOperationResult.AlreadyForgotten(factId);
        }

        if (expectedVersion != null && expectedVersion != fact.getVersion()) {
            return new MemoryOperationResult.VersionConflict(fact);
        }

        // Verify access to source project — moving FROM an inaccessible project is denied
        if (fact.getProjectId() != null
                && !projectAccessPolicy.canAccess(tenantId, userId, fact.getProjectId())) {
            return new MemoryOperationResult.Unauthorized(
                    "No access to source project");
        }

        String effectiveProjectId = (newProjectId != null && !newProjectId.isBlank())
                ? newProjectId : null;

        // No-op: already in the requested scope
        String currentProjectId = fact.getProjectId();
        if (Objects.equals(currentProjectId, effectiveProjectId)) {
            return new MemoryOperationResult.ScopeChanged(fact);
        }

        // Verify access to target project
        if (effectiveProjectId != null
                && !projectAccessPolicy.canAccess(tenantId, userId, effectiveProjectId)) {
            return new MemoryOperationResult.Unauthorized(
                    "No access to target project");
        }

        fact.setProjectId(effectiveProjectId);
        fact.setLastModifiedBy(ActorType.USER.toStorageValue());

        try {
            repository.save(fact);
        } catch (ObjectOptimisticLockingFailureException e) {
            log.debug("Optimistic lock conflict on scope change: {}", factId);
            UserFact current = repository.findByIdAndTenantIdAndUserId(
                    factId, tenantId, userId).orElse(null);
            return new MemoryOperationResult.VersionConflict(current);
        }

        scheduleVectorIndexAfterCommit(fact);

        recordIdentifiedOutcome(identity, "SCOPE_CHANGED", fact.getId(),
                "{\"factId\":\"" + fact.getId() + "\"}");

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.FACT_SCOPE_CHANGED,
                                AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .resourceId(fact.getId())
                        .build());

        return new MemoryOperationResult.ScopeChanged(fact);
    }

    private static final Sort EXPORT_ORDER =
            Sort.by("createdAt").ascending().and(Sort.by("id").ascending());

    @Transactional(readOnly = true)
    public MemoryExportResponse exportFacts(String tenantId, String userId) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkExport(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryExportResponse(2, tenantId, Instant.now(), 0, List.of());
        }

        Set<String> inaccessible = resolveInaccessibleProjectIds(tenantId, userId);
        List<MemoryExportEntry> entries = new ArrayList<>();
        int page = 0;
        Page<UserFact> batch;
        do {
            batch = inaccessible.isEmpty()
                    ? repository.findAllByTenantIdAndUserIdAndForgottenFalse(
                            tenantId, userId,
                            PageRequest.of(page, QUERY_FETCH_LIMIT, EXPORT_ORDER))
                    : repository.findAccessibleFacts(
                            tenantId, userId, inaccessible,
                            PageRequest.of(page, QUERY_FETCH_LIMIT, EXPORT_ORDER));
            for (UserFact fact : batch.getContent()) {
                entries.add(MemoryExportEntry.from(fact));
            }
            page++;
        } while (batch.hasNext());

        return new MemoryExportResponse(2, tenantId, Instant.now(), entries.size(), entries);
    }

    @Transactional
    public MemoryOperationResult.ImportResult importFacts(String tenantId, String userId,
                                                          MemoryImportRequest request) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkImport(tenantId);
        if (!policyResult.allowed()) {
            int totalInFile = request.facts() != null ? request.facts().size() : 0;
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, request.version(), 0, 0, 0, 0, 0, totalInFile,
                    policyResult.reason()));
        }

        int totalInFile = request.facts() != null ? request.facts().size() : 0;
        int fmtVersion = request.version();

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

        if (request.facts() == null || request.facts().isEmpty()) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    totalInFile, fmtVersion, 0, 0, 0, 0, 0, 0,
                    "No facts to import."));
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
            if (entry == null || entry.content() == null || entry.content().isBlank()
                    || entry.content().length() > MAX_CONTENT_LENGTH) {
                skippedValidation++;
                continue;
            }

            String normalizedContent = entry.content().strip().toLowerCase(Locale.ROOT);
            String projectId = entry.projectId() != null && !entry.projectId().isBlank()
                    ? entry.projectId() : null;

            if (projectId != null
                    && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
                skippedProjectDenied++;
                continue;
            }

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

            if (repository.existsForgottenWithContent(tenantId, userId, projectId, normalizedContent)) {
                skippedResurrection++;
                continue;
            }

            if (correctionRepository.existsSupersededContentInScope(
                    tenantId, userId, projectId, normalizedContent)) {
                skippedResurrection++;
                continue;
            }

            if (activeCount >= maxFacts) {
                skippedQuotaExceeded++;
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
                fact.setMetadata(mergeMetadataField(
                        fact.getMetadata(), "claimed_origin_author", entry.originAuthor()));
            }

            repository.save(fact);
            scheduleVectorIndexAfterCommit(fact);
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

    /**
     * Server-owned import preview. Evaluates each entry without persisting,
     * caches the payload with a SHA-256 digest token for confirmation.
     * Resurrection entries are marked as warnings (not blocked).
     */
    @Transactional(readOnly = true)
    public ImportPreviewResponse previewImport(
            String tenantId, String userId, MemoryImportRequest request) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        int totalInFile = request.facts() != null ? request.facts().size() : 0;
        if (request.facts() == null || request.facts().isEmpty()) {
            return new ImportPreviewResponse(null, 0, 0, 0, 0, 0, 0, 0,
                    List.of(), Instant.now(), null);
        }

        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        int maxFacts = resolveMaxFacts(tenantId);
        Set<String> batchSeen = new HashSet<>();

        List<ImportPreviewEntry> entries = new ArrayList<>();
        int willImport = 0;
        int willSkipDuplicate = 0;
        int willSkipResurrection = 0;
        int willSkipProjectDenied = 0;
        int willSkipQuotaExceeded = 0;
        int willSkipValidation = 0;

        for (MemoryImportEntry entry : request.facts()) {
            String outcome = evaluateImportEntry(
                    entry, tenantId, userId, batchSeen,
                    activeCount + willImport, maxFacts);
            NormalizationResult norm = normalizeCategory(
                    entry != null ? entry.category() : null);
            String projectId = entry != null && entry.projectId() != null
                    && !entry.projectId().isBlank() ? entry.projectId() : null;
            entries.add(new ImportPreviewEntry(
                    entry != null ? entry.content() : null,
                    norm.category(),
                    projectId,
                    outcome));

            switch (outcome) {
                case "WILL_IMPORT" -> willImport++;
                case "DUPLICATE" -> willSkipDuplicate++;
                case "RESURRECTION_WARNING" -> willSkipResurrection++;
                case "PROJECT_DENIED" -> willSkipProjectDenied++;
                case "QUOTA_EXCEEDED" -> willSkipQuotaExceeded++;
                case "VALIDATION_FAILED" -> willSkipValidation++;
                default -> willSkipValidation++;
            }
        }

        String digest = computeImportDigest(tenantId, userId, request);
        String previewKey = java.util.UUID.randomUUID().toString();
        String operationToken = tokenService.issueToken(
                tenantId, userId, "IMPORT_CONFIRM");
        Instant expiresAt = Instant.now().plus(ImportPreviewCache.TTL);
        ImportPreviewResponse preview = new ImportPreviewResponse(
                previewKey, totalInFile, willImport, willSkipDuplicate,
                willSkipResurrection, willSkipProjectDenied,
                willSkipQuotaExceeded, willSkipValidation, entries, expiresAt,
                operationToken);

        importPreviewCache.put(previewKey, tenantId, userId, request, preview,
                digest, operationToken);
        return preview;
    }

    /**
     * Evaluate a single import entry without persisting.
     * Returns the predicted outcome string.
     */
    String evaluateImportEntry(
            MemoryImportEntry entry, String tenantId, String userId,
            Set<String> batchSeen, long currentActiveCount, int maxFacts) {
        if (entry == null || entry.content() == null || entry.content().isBlank()
                || entry.content().length() > MAX_CONTENT_LENGTH) {
            return "VALIDATION_FAILED";
        }

        String normalizedContent = entry.content().strip().toLowerCase(Locale.ROOT);
        String projectId = entry.projectId() != null && !entry.projectId().isBlank()
                ? entry.projectId() : null;

        if (projectId != null
                && !projectAccessPolicy.canAccess(tenantId, userId, projectId)) {
            return "PROJECT_DENIED";
        }

        String scopeKey = (projectId != null ? projectId : "") + ":" + normalizedContent;
        if (!batchSeen.add(scopeKey)) {
            return "DUPLICATE";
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
            return "DUPLICATE";
        }

        if (repository.existsForgottenWithContent(tenantId, userId, projectId, normalizedContent)) {
            return "RESURRECTION_WARNING";
        }

        if (correctionRepository.existsSupersededContentInScope(
                tenantId, userId, projectId, normalizedContent)) {
            return "RESURRECTION_WARNING";
        }

        if (currentActiveCount >= maxFacts) {
            return "QUOTA_EXCEEDED";
        }

        return "WILL_IMPORT";
    }

    private String computeImportDigest(
            String tenantId, String userId, MemoryImportRequest request) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(tenantId.getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            md.update(userId.getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            byte[] payload = objectMapper.writeValueAsBytes(request);
            md.update(payload);
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute import digest", e);
        }
    }

    /**
     * Confirm a previously previewed import. Re-evaluates all entries
     * (identity/scope/policy re-evaluation per spec §3.14).
     * If allowResurrection is true, resurrection-warned entries become new facts.
     *
     * @return ImportResult on success, or appropriate error variant
     */
    @Transactional
    public MemoryOperationResult confirmImport(
            String tenantId, String userId,
            String previewToken, boolean allowResurrection,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkImport(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        // Identity from signed token issued at preview. The token's embedded
        // timestamps are authoritative — no independent identity creation.
        String importCanonical = canonicalizeImportPayload(previewToken, allowResurrection);
        IdentityAdmission importAdmission = resolveManagementIdentity(
                operationToken, tenantId, userId, "IMPORT_CONFIRM", importCanonical);
        VerifiedOperationIdentity importIdentity;
        switch (importAdmission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> importIdentity = a.identity();
        }
        Optional<MemoryOperationResult> ledgerPrior =
                checkPriorOutcome(importIdentity, tenantId, userId);
        if (ledgerPrior.isPresent()) {
            return ledgerPrior.get();
        }

        Optional<ImportPreviewCache.CachedPreview> cached =
                importPreviewCache.get(previewToken);
        if (cached.isEmpty()) {
            return new MemoryOperationResult.ExpiredIdentity(
                    "Preview token expired or not found");
        }

        ImportPreviewCache.CachedPreview preview = cached.get();
        if (!tenantId.equals(preview.tenantId()) || !userId.equals(preview.userId())) {
            return new MemoryOperationResult.Unauthorized(
                    "Preview token does not belong to the requesting user");
        }

        // Cross-token validation: the operation token must match the one
        // issued with this specific preview. Prevents using a token from
        // one preview to confirm a different one.
        if (preview.operationToken() != null
                && !preview.operationToken().equals(operationToken)) {
            return new MemoryOperationResult.Unauthorized(
                    "Operation token does not match this preview");
        }

        // Lost-response recovery: if already confirmed, return the cached result
        if (preview.isCompleted()) {
            return preview.completedResult();
        }

        MemoryImportRequest request = preview.request();

        if (request.facts() == null || request.facts().isEmpty()) {
            return new MemoryOperationResult.ImportResult(buildImportSummary(
                    0, request.version(), 0, 0, 0, 0, 0, 0,
                    "No facts to import."));
        }

        int totalInFile = request.facts().size();
        int fmtVersion = request.version();

        advisoryLockService.acquireLock("memory_quota", tenantId, userId);
        long activeCount = repository.countByTenantIdAndUserIdAndForgottenFalse(
                tenantId, userId);
        int maxFacts = resolveMaxFacts(tenantId);
        Set<String> batchSeen = new HashSet<>();

        int imported = 0;
        int skippedDuplicate = 0;
        int skippedResurrection = 0;
        int skippedProjectDenied = 0;
        int skippedQuotaExceeded = 0;
        int skippedValidation = 0;

        for (MemoryImportEntry entry : request.facts()) {
            String outcome = evaluateImportEntry(
                    entry, tenantId, userId, batchSeen,
                    activeCount + imported, maxFacts);

            if ("RESURRECTION_WARNING".equals(outcome)) {
                if (allowResurrection) {
                    outcome = "WILL_IMPORT";
                } else {
                    skippedResurrection++;
                    continue;
                }
            }

            switch (outcome) {
                case "WILL_IMPORT" -> {
                    String projectId = entry.projectId() != null
                            && !entry.projectId().isBlank() ? entry.projectId() : null;
                    NormalizationResult norm = normalizeCategory(entry.category());
                    UserFact fact = new UserFact(
                            tenantId, userId, entry.content().strip(),
                            norm.category(), null, projectId, null);
                    fact.setOriginAuthor(OriginAuthor.UNKNOWN.toStorageValue());
                    fact.setLastModifiedBy(ActorType.IMPORT.toStorageValue());
                    fact.setExtractionMethod(ExtractionMethod.IMPORT.toStorageValue());
                    fact.setSource(entry.source() != null ? entry.source() : "import");
                    if (norm.metadata() != null) {
                        fact.setMetadata(norm.metadata());
                    }
                    repository.save(fact);
                    scheduleVectorIndexAfterCommit(fact);
                    imported++;
                }
                case "DUPLICATE" -> skippedDuplicate++;
                case "PROJECT_DENIED" -> skippedProjectDenied++;
                case "QUOTA_EXCEEDED" -> skippedQuotaExceeded++;
                default -> skippedValidation++;
            }
        }

        int skipped = skippedDuplicate + skippedResurrection + skippedProjectDenied
                + skippedQuotaExceeded + skippedValidation;

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.IMPORTED, AuditResourceType.USER_FACT)
                        .actorId(userId)
                        .build());

        MemoryOperationResult.ImportResult importResult =
                new MemoryOperationResult.ImportResult(buildImportSummary(
                        totalInFile, fmtVersion, imported,
                        skippedDuplicate, skippedResurrection, skippedProjectDenied,
                        skippedQuotaExceeded, skippedValidation,
                        "Import complete: " + imported + " imported, " + skipped + " skipped."));
        importPreviewCache.markCompleted(previewToken, importResult);

        // Record durable import outcome in the operation ledger.
        String importOutcome = "{\"imported\":" + imported + ",\"skipped\":" + skipped + "}";
        recordIdentifiedOutcome(importIdentity, "IMPORT_CONFIRMED", null, importOutcome);

        return importResult;
    }

    ImportPreviewCache getImportPreviewCache() {
        return importPreviewCache;
    }

    @Transactional(readOnly = true)
    public MemoryStatsResponse getStats(String tenantId, String userId) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkListView(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryStatsResponse(0, 0, Map.of(), 0, 0);
        }

        long totalFacts = repository.countByTenantIdAndUserIdAndForgottenFalse(tenantId, userId);
        List<Object[]> rawCounts = repository.countByCategory(tenantId, userId);
        Map<String, Long> categoryCounts = new LinkedHashMap<>();
        for (Object[] row : rawCounts) {
            categoryCounts.put((String) row[0], (Long) row[1]);
        }

        // Subtract facts from projects the user can no longer access
        Set<String> inaccessible = resolveInaccessibleProjectIds(tenantId, userId);
        if (!inaccessible.isEmpty()) {
            long inaccessibleCount = repository
                    .countByTenantIdAndUserIdAndProjectIdInAndForgottenFalse(
                            tenantId, userId, inaccessible);
            totalFacts = Math.max(0, totalFacts - inaccessibleCount);

            List<Object[]> inaccessibleCategoryCounts =
                    repository.countByCategoryForProjects(tenantId, userId, inaccessible);
            for (Object[] row : inaccessibleCategoryCounts) {
                String cat = (String) row[0];
                long count = (Long) row[1];
                categoryCounts.merge(cat, -count, Long::sum);
            }
            categoryCounts.entrySet().removeIf(e -> e.getValue() <= 0);
        }

        Instant sevenDaysAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        long recentlyAdded;
        long recentlyAccessed;
        if (inaccessible.isEmpty()) {
            recentlyAdded = repository.countByTenantIdAndUserIdAndForgottenFalseAndCreatedAtAfter(
                    tenantId, userId, sevenDaysAgo);
            recentlyAccessed = repository.countRecentlyAccessed(
                    tenantId, userId, sevenDaysAgo);
        } else {
            recentlyAdded = repository.countAccessibleRecentlyAdded(
                    tenantId, userId, inaccessible, sevenDaysAgo);
            recentlyAccessed = repository.countAccessibleRecentlyAccessed(
                    tenantId, userId, inaccessible, sevenDaysAgo);
        }

        return new MemoryStatsResponse(
                totalFacts, resolveMaxFacts(tenantId), categoryCounts,
                recentlyAdded, recentlyAccessed);
    }

    @Transactional
    public int batchForget(String tenantId, String userId, List<String> factIds) {
        MemoryOperationResult result = batchForgetV2(tenantId, userId, factIds);
        if (result instanceof MemoryOperationResult.BatchForgetResult r) {
            return r.forgottenCount();
        }
        return 0;
    }

    /**
     * Batch forget with per-entry outcome tracking.
     * Returns FORGOTTEN / ALREADY_FORGOTTEN / NOT_FOUND per fact ID.
     */
    @Transactional
    public MemoryOperationResult batchForgetV2(
            String tenantId, String userId, List<String> factIds) {
        return batchForgetV2(tenantId, userId, factIds, null);
    }

    @Transactional
    public MemoryOperationResult batchForgetV2(
            String tenantId, String userId, List<String> factIds,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        if (factIds == null || factIds.isEmpty()) {
            return new MemoryOperationResult.BatchForgetResult(Map.of(), 0);
        }

        String canonical = canonicalizeBatchForgetPayload(factIds);
        IdentityAdmission admission = resolveManagementIdentity(
                operationToken, tenantId, userId, "BATCH_FORGET", canonical);
        VerifiedOperationIdentity identity;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> identity = a.identity();
        }
        Optional<MemoryOperationResult> prior =
                checkPriorOutcome(identity, tenantId, userId);
        if (prior.isPresent()) {
            return prior.get();
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkManualForget(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        List<UserFact> allFound = repository.findAllByIdInAndTenantIdAndUserId(
                factIds, tenantId, userId);
        Map<String, UserFact> byId = new LinkedHashMap<>();
        for (UserFact f : allFound) {
            byId.put(f.getId(), f);
        }

        Map<String, String> outcomes = new LinkedHashMap<>();
        List<UserFact> toSave = new ArrayList<>();
        int forgottenCount = 0;

        for (String id : factIds) {
            UserFact fact = byId.get(id);
            if (fact == null) {
                outcomes.put(id, "NOT_FOUND");
            } else if (fact.isForgotten()) {
                outcomes.put(id, "ALREADY_FORGOTTEN");
            } else {
                fact.forget(ActorType.USER);
                toSave.add(fact);
                outcomes.put(id, "FORGOTTEN");
                forgottenCount++;
            }
        }

        if (!toSave.isEmpty()) {
            repository.saveAll(toSave);
            for (UserFact fact : toSave) {
                scheduleVectorRemoveAfterCommit(fact.getId());
                auditService.record(
                        AuditEntry.builder(tenantId, AuditAction.FACT_BATCH_FORGOTTEN,
                                        AuditResourceType.USER_FACT)
                                .actorId(userId)
                                .resourceId(fact.getId())
                                .build());
            }
        }

        String batchCanonical = serializeBatchForgetCanonical(outcomes, forgottenCount);
        recordIdentifiedOutcome(identity, "BATCH_FORGET", null, batchCanonical);

        return new MemoryOperationResult.BatchForgetResult(outcomes, forgottenCount);
    }

    private String serializeBatchForgetCanonical(
            Map<String, String> outcomes, int forgottenCount) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("outcomes", outcomes);
            data.put("forgottenCount", forgottenCount);
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            return "{\"forgottenCount\":" + forgottenCount + "}";
        }
    }

    /**
     * Forget all active facts in a given scope (project or global) for a user.
     *
     * @param projectId specific project ID, or null for global-scope facts
     * @return number of facts forgotten
     */
    @Transactional
    public MemoryOperationResult forgetByScope(
            String tenantId, String userId, String projectId) {
        return forgetByScope(tenantId, userId, projectId, null);
    }

    @Transactional
    public MemoryOperationResult forgetByScope(
            String tenantId, String userId, String projectId,
            String operationToken) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");

        String canonical = canonicalizeScopeForgetPayload(projectId);
        IdentityAdmission admission = resolveManagementIdentity(
                operationToken, tenantId, userId, "FORGET_BY_SCOPE", canonical);
        VerifiedOperationIdentity identity;
        switch (admission) {
            case IdentityAdmission.Denied d -> { return d.error(); }
            case IdentityAdmission.Admitted a -> identity = a.identity();
        }
        Optional<MemoryOperationResult> prior =
                checkPriorOutcome(identity, tenantId, userId);
        if (prior.isPresent()) {
            return prior.get();
        }

        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkManualForget(tenantId);
        if (!policyResult.allowed()) {
            return new MemoryOperationResult.PolicyDenied(policyResult.reason());
        }

        // Per §5a: the user retains the right to forget their own facts after
        // project access revocation. Deletion does not disclose fact content
        // (the Forgotten result returns only the count). No project access
        // check is required for the user's own scope-level deletion.
        List<String> affectedIds;
        int count;
        if (projectId != null && !projectId.isBlank()) {
            affectedIds = repository.findActiveIdsByProjectIdAndUser(
                    projectId, tenantId, userId);
            count = repository.forgetByProjectIdAndUser(projectId, tenantId, userId);
        } else {
            affectedIds = repository.findActiveGlobalIdsByUser(tenantId, userId);
            count = repository.forgetGlobalByUser(tenantId, userId);
        }

        for (String factId : affectedIds) {
            scheduleVectorRemoveAfterCommit(factId);
        }

        recordIdentifiedOutcome(identity, "FORGOTTEN_BY_SCOPE", null,
                "{\"count\":" + count + "}");

        if (count > 0) {
            String scope = (projectId != null && !projectId.isBlank())
                    ? projectId : "global";
            auditService.record(
                    AuditEntry.builder(tenantId, AuditAction.FACT_BATCH_FORGOTTEN,
                                    AuditResourceType.USER_FACT)
                            .actorId(userId)
                            .details("scopeForget:" + scope + ",count:" + count)
                            .build());
        }

        return new MemoryOperationResult.Forgotten(List.of(), count);
    }

    static final int QUERY_FETCH_LIMIT = 2000;
    private static final Pageable FETCH_PAGE = PageRequest.of(0, QUERY_FETCH_LIMIT);

    private List<UserFact> loadVisibleFacts(String tenantId, String userId, String projectId) {
        if (tenantId == null || tenantId.isBlank() || userId == null || userId.isBlank()
                || (projectId != null && !projectAccessPolicy.canAccess(tenantId, userId, projectId))) {
            return List.of();
        }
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
                toJsonObject("originalCategory", category.strip()));
    }

    @Transactional(readOnly = true)
    public Page<FactCorrection> listCorrections(String tenantId, String userId,
                                                 Pageable pageable) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkListView(tenantId);
        if (!policyResult.allowed()) {
            return Page.empty();
        }

        pageable = capPageSize(pageable);
        // Use resolveInaccessibleProjectIdsAll to include forgotten facts —
        // corrections may reference forgotten predecessors in inaccessible projects.
        Set<String> inaccessible = resolveInaccessibleProjectIdsAll(tenantId, userId);
        if (inaccessible.isEmpty()) {
            return correctionRepository.findCorrectionsWithValidLinks(
                    tenantId, userId, pageable);
        }
        return correctionRepository.findAccessibleCorrections(
                tenantId, userId, inaccessible, pageable);
    }

    @Transactional(readOnly = true)
    public List<FactCorrection> listCorrectionsForFact(String tenantId, String userId,
                                                        String factId) {
        MemoryOperationPolicy.PolicyResult policyResult =
                operationPolicy.checkListView(tenantId);
        if (!policyResult.allowed()) {
            return List.of();
        }

        // Check project access for the target fact (active or forgotten)
        Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                factId, tenantId, userId);
        if (fact.isEmpty()) {
            return List.of();
        }
        if (fact.get().getProjectId() != null
                && !projectAccessPolicy.canAccess(
                        tenantId, userId, fact.get().getProjectId())) {
            return List.of();
        }
        // Filter corrections where successor fact is missing or in inaccessible project.
        // Uses SQL-level filtering to avoid N+1 queries on successor facts.
        Set<String> inaccessible = resolveInaccessibleProjectIdsAll(tenantId, userId);
        Pageable bounded = PageRequest.of(0, 200);
        if (inaccessible.isEmpty()) {
            return correctionRepository.findCorrectionsForFactWithValidLinks(
                    factId, tenantId, userId, bounded);
        }
        return correctionRepository.findAccessibleCorrectionsForFact(
                factId, tenantId, userId, inaccessible, bounded);
    }

    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() {};

    private String mergeMetadataField(String existingMeta, String key, String value) {
        try {
            Map<String, Object> map;
            if (existingMeta != null && !existingMeta.isBlank()) {
                map = objectMapper.readValue(existingMeta, MAP_TYPE);
            } else {
                map = new HashMap<>();
            }
            map.put(key, value);
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            log.warn("Failed to merge metadata field '{}', falling back to standalone", key, e);
            return toJsonObject(key, value);
        }
    }

    private String toJsonObject(String key, String value) {
        try {
            return objectMapper.writeValueAsString(Map.of(key, value));
        } catch (Exception e) {
            log.error("ObjectMapper serialization failed for key '{}'", key, e);
            return "{}";
        }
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


    // ── Operation identity helpers ──────────────────────────────────────

    /**
     * Two-state admission result for operation identity verification.
     * Fail-closed: callers must handle Denied explicitly rather than
     * silently proceeding without identity.
     */
    sealed interface IdentityAdmission {
        record Admitted(VerifiedOperationIdentity identity) implements IdentityAdmission {}
        record Denied(MemoryOperationResult error) implements IdentityAdmission {}
    }

    /**
     * Resolves a management API operation identity from a server-issued token.
     * Fail-closed: null/blank/invalid tokens produce {@link IdentityAdmission.Denied}.
     *
     * <p>Temporal validity is taken directly from the token's embedded
     * {@code expiresAt} — set at issuance, immutable, and independent of
     * subsequent configuration changes.</p>
     */
    IdentityAdmission resolveManagementIdentity(
            String operationToken, String tenantId, String userId,
            String commandType, String canonicalPayload) {
        if (operationToken == null || operationToken.isBlank()) {
            return new IdentityAdmission.Denied(
                    new MemoryOperationResult.InvalidInput(
                            "operationToken", "required"));
        }
        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                tokenService.verifyToken(operationToken, tenantId, userId);
        if (verified.isEmpty()) {
            return new IdentityAdmission.Denied(
                    new MemoryOperationResult.InvalidInput(
                            "operationToken", "invalid or expired"));
        }
        MemoryOperationTokenService.VerifiedToken token = verified.get();
        if (!commandType.equals(token.commandType())) {
            log.warn("Operation token commandType mismatch: expected={}, got={}",
                    commandType, token.commandType());
            return new IdentityAdmission.Denied(
                    new MemoryOperationResult.InvalidInput(
                            "operationToken", "command type mismatch"));
        }
        String hash = operationLedger.computeManagementIdentity(
                tenantId, userId, commandType, token.nonce()).hash();
        Instant issuedAt = Instant.ofEpochSecond(token.issuedAt());
        Instant expiresAt = Instant.ofEpochSecond(token.expiresAt());
        String payloadHash = MemoryOperationLedger.computePayloadHash(canonicalPayload);
        return new IdentityAdmission.Admitted(new VerifiedOperationIdentity(
                hash, tenantId, userId, commandType,
                issuedAt, expiresAt, payloadHash,
                VerifiedOperationIdentity.OriginKind.MANAGEMENT));
    }

    /**
     * Constructs a tool-dispatched identity from the execution reservation.
     *
     * <p>Pure construction — no ledger query, no config lookup. The
     * {@code reservationId} is the authoritative identity hash from
     * {@code ToolExecutionLedger.Reservation.id()}, and {@code expiresAt}
     * is pre-computed by the dispatcher before handler execution.</p>
     *
     * <p>Different execution reservations with the same provider toolCallId
     * produce different identity hashes because the reservation id includes
     * the unique executionId.</p>
     *
     * @param reservationId    SHA-256 identity from execution reservation
     * @param issuedAt         authoritative issuance timestamp from reservation
     * @param expiresAt        pre-computed expiry from dispatcher
     * @param canonicalPayload deterministic JSON of semantically significant intent fields
     */
    VerifiedOperationIdentity buildToolIdentity(
            String tenantId, String userId,
            String commandType, String reservationId,
            Instant issuedAt, Instant expiresAt,
            String canonicalPayload) {
        String payloadHash = MemoryOperationLedger.computePayloadHash(canonicalPayload);
        return new VerifiedOperationIdentity(
                reservationId, tenantId, userId, commandType,
                issuedAt, expiresAt, payloadHash,
                VerifiedOperationIdentity.OriginKind.TOOL_CALL);
    }

    /**
     * Fail-closed admission gate: rejects expired identities before any
     * ledger or mutation work begins.
     */
    IdentityAdmission admitIdentity(VerifiedOperationIdentity identity) {
        if (identity.isExpiredAt(Instant.now())) {
            return new IdentityAdmission.Denied(
                    new MemoryOperationResult.ExpiredIdentity(
                            "Operation identity has expired"));
        }
        return new IdentityAdmission.Admitted(identity);
    }

    /**
     * Checks the ledger for a prior outcome of an identified operation.
     *
     * <p>Five ordered checks apply:</p>
     * <ol>
     *   <li><b>Identity expired</b>: reject with {@code ExpiredIdentity}.</li>
     *   <li><b>Past replay window</b> ({@code expiresAt} past): block
     *       re-execution with {@code AlreadyApplied(null)} — no content
     *       disclosure. Tombstones (cleared payloadHash) are caught here.</li>
     *   <li><b>Legacy entry without payloadHash</b>: block content disclosure
     *       with {@code AlreadyApplied(null)} — prevents unbound replay.</li>
     *   <li><b>Payload binding</b>: within replay window, verify the current
     *       request carries the same payload as the original.</li>
     *   <li><b>Reconstruct</b>: within replay window with valid binding,
     *       return the full result.</li>
     * </ol>
     */
    Optional<MemoryOperationResult> checkPriorOutcome(
            VerifiedOperationIdentity identity, String tenantId, String userId) {
        Optional<MemoryOperationLedger.PriorOutcome> prior =
                operationLedger.findPriorOutcome(identity.hash());
        if (prior.isEmpty()) {
            return Optional.empty();
        }
        MemoryOperationLedger.PriorOutcome p = prior.get();
        // 1. Identity expired — reject outright.
        if (operationLedger.isExpired(p)) {
            return Optional.of(new MemoryOperationResult.ExpiredIdentity(
                    "Operation identity has expired"));
        }
        // 2. Past replay window — block re-execution without content disclosure.
        // Tombstones have cleared payloadHash and are always past replay window.
        Instant now = Instant.now();
        if (p.expiresAt() != null && now.isAfter(p.expiresAt())) {
            return Optional.of(new MemoryOperationResult.AlreadyApplied(null));
        }
        // 3. Legacy entry without payload binding — block content disclosure.
        if (p.payloadHash() == null) {
            return Optional.of(new MemoryOperationResult.AlreadyApplied(null));
        }
        // 4. Within replay window: verify payload binding.
        Optional<String> bindingError =
                operationLedger.verifyPayloadBinding(p, identity.payloadHash());
        if (bindingError.isPresent()) {
            return Optional.of(new MemoryOperationResult.InvalidInput(
                    "operationToken", bindingError.get()));
        }
        // 5. Full result reconstruction within replay window.
        return Optional.of(reconstructResult(p, tenantId, userId));
    }

    /**
     * Records an outcome for an identified operation in the ledger.
     */
    void recordIdentifiedOutcome(VerifiedOperationIdentity identity,
                                  String outcome, String resultFactId,
                                  String canonicalOutcome) {
        operationLedger.recordOutcome(identity, outcome, resultFactId,
                canonicalOutcome);
    }

    /**
     * Reconstructs a result from a prior operation outcome. Checks project
     * access on loaded facts before disclosing content — a subsequent scope
     * or access change must not leak data through replay. The historical
     * operation status is preserved; only content disclosure is gated.
     */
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
                        if (isProjectInaccessible(fact.get(), tenantId, userId)) {
                            yield new MemoryOperationResult.AlreadyApplied(null);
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
                        if (isProjectInaccessible(fact.get(), tenantId, userId)) {
                            yield new MemoryOperationResult.AlreadyApplied(null);
                        }
                        yield new MemoryOperationResult.AlreadyApplied(fact.get());
                    }
                }
                yield new MemoryOperationResult.NotFound();
            }
            case "RESURRECTION_BLOCKED" ->
                    new MemoryOperationResult.ResurrectionBlocked(prior.resultFactId());
            case "CONSERVATIVE_SKIP" ->
                    new MemoryOperationResult.ConservativeSkip("previously skipped");
            case "SUPERSEDED" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    if (fact.isPresent()) {
                        if (fact.get().isForgotten()
                                || isProjectInaccessible(fact.get(), tenantId, userId)) {
                            yield new MemoryOperationResult.AlreadyApplied(null);
                        }
                        yield new MemoryOperationResult.AlreadyApplied(fact.get());
                    }
                }
                yield new MemoryOperationResult.AlreadyApplied(null);
            }
            case "REJECTED" ->
                    new MemoryOperationResult.InvalidInput("relation", "previously rejected");
            case "FORGOTTEN" ->
                    // Replay of a forget operation: confirm the count but never
                    // disclose the content of a forgotten fact.
                    reconstructForgotten(prior);
            case "CORRECTED" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    if (fact.isPresent()
                            && !isProjectInaccessible(fact.get(), tenantId, userId)) {
                        yield new MemoryOperationResult.AlreadyApplied(fact.get());
                    }
                }
                yield new MemoryOperationResult.AlreadyApplied(null);
            }
            case "SCOPE_CHANGED" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    if (fact.isPresent()
                            && !isProjectInaccessible(fact.get(), tenantId, userId)) {
                        yield new MemoryOperationResult.ScopeChanged(fact.get());
                    }
                }
                yield new MemoryOperationResult.AlreadyApplied(null);
            }
            case "VERSION_CONFLICT" -> {
                if (prior.resultFactId() != null) {
                    Optional<UserFact> fact = repository.findByIdAndTenantIdAndUserId(
                            prior.resultFactId(), tenantId, userId);
                    yield new MemoryOperationResult.VersionConflict(fact.orElse(null));
                }
                yield new MemoryOperationResult.VersionConflict(null);
            }
            case "NOT_FOUND" ->
                    new MemoryOperationResult.NotFound();
            case "ALREADY_FORGOTTEN" ->
                    new MemoryOperationResult.AlreadyForgotten(
                            prior.resultFactId() != null ? prior.resultFactId() : "");
            case "BATCH_FORGET" ->
                    reconstructBatchForget(prior);
            case "FORGOTTEN_BY_SCOPE" ->
                    reconstructForgotten(prior);
            case "GROUNDING_FAILED" ->
                    new MemoryOperationResult.GroundingFailed("previously failed grounding");
            case "SOURCE_REVISION_MISMATCH" ->
                    new MemoryOperationResult.SourceRevisionMismatch(0, 0);
            case "QUOTA_EXCEEDED" ->
                    new MemoryOperationResult.QuotaExceeded(0, 0);
            case "NO_MATCHES" ->
                    new MemoryOperationResult.NoMatches();
            case "NEEDS_CLARIFICATION" ->
                    new MemoryOperationResult.NeedsClarification(List.of());
            case "IMPORT_CONFIRMED" ->
                    reconstructImportConfirmed(prior);
            default ->
                    new MemoryOperationResult.AlreadyApplied(null);
        };
    }

    private MemoryOperationResult reconstructForgotten(
            MemoryOperationLedger.PriorOutcome prior) {
        int count = 1;
        if (prior.canonicalOutcome() != null) {
            try {
                var node = objectMapper.readTree(prior.canonicalOutcome());
                if (node.has("count")) {
                    count = node.get("count").intValue();
                }
            } catch (Exception ignored) {
                // Fall back to default count
            }
        }
        return new MemoryOperationResult.Forgotten(List.of(), count);
    }

    @SuppressWarnings("unchecked")
    private MemoryOperationResult reconstructBatchForget(
            MemoryOperationLedger.PriorOutcome prior) {
        if (prior.canonicalOutcome() != null) {
            try {
                var node = objectMapper.readTree(prior.canonicalOutcome());
                int forgottenCount = node.has("forgottenCount")
                        ? node.get("forgottenCount").intValue() : 0;
                Map<String, String> outcomes = new LinkedHashMap<>();
                if (node.has("outcomes")) {
                    var outcomesNode = node.get("outcomes");
                    outcomesNode.properties().forEach(
                            e -> outcomes.put(e.getKey(), e.getValue().asString()));
                }
                return new MemoryOperationResult.BatchForgetResult(
                        outcomes, forgottenCount);
            } catch (Exception ignored) {
                // Fall back to empty result
            }
        }
        return new MemoryOperationResult.BatchForgetResult(Map.of(), 0);
    }

    private MemoryOperationResult reconstructImportConfirmed(
            MemoryOperationLedger.PriorOutcome prior) {
        int imported = 0;
        int skipped = 0;
        if (prior.canonicalOutcome() != null) {
            try {
                var node = objectMapper.readTree(prior.canonicalOutcome());
                if (node.has("imported")) {
                    imported = node.get("imported").intValue();
                }
                if (node.has("skipped")) {
                    skipped = node.get("skipped").intValue();
                }
            } catch (Exception ignored) {
                // Fall back to zero counts
            }
        }
        return new MemoryOperationResult.ImportResult(buildImportSummary(
                imported + skipped, 2, imported, 0, 0, 0, 0, skipped,
                "Import complete: " + imported + " imported, " + skipped + " skipped."));
    }

    private boolean isProjectInaccessible(UserFact fact, String tenantId, String userId) {
        return fact.getProjectId() != null
                && !projectAccessPolicy.canAccess(tenantId, userId, fact.getProjectId());
    }

    // ── Canonical payload computation ────────────────────────────────────

    /**
     * Serializes intent fields as deterministic JSON for payload binding.
     * TreeMap ensures alphabetical key ordering; ObjectMapper produces
     * a stable string for the same input.
     */
    private String canonicalizePayload(TreeMap<String, Object> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (Exception e) {
            throw new IllegalStateException("Canonical payload serialization failed", e);
        }
    }

    /**
     * Canonical payload for a store (REMEMBER / CREATE) operation.
     * Includes all semantically significant fields of the command.
     */
    String canonicalizeStorePayload(String content, String category,
                                     String projectId, FactRelation relation,
                                     Integer sourceMessageRevision) {
        var fields = new TreeMap<String, Object>();
        fields.put("category", category);
        fields.put("content", content);
        fields.put("relTarget", relation != null ? relation.target() : null);
        fields.put("relType", relation != null && relation.type() != null
                ? relation.type().name() : null);
        fields.put("scope", projectId);
        fields.put("srcRev", sourceMessageRevision);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for a forget-by-description operation.
     */
    String canonicalizeForgetPayload(String description, String projectId) {
        var fields = new TreeMap<String, Object>();
        fields.put("desc", description);
        fields.put("scope", projectId);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for an update (CORRECTED) operation.
     * Includes expectedVersion — a different version means a different intent.
     */
    String canonicalizeUpdatePayload(String factId, String content,
                                      String category, Long expectedVersion) {
        var fields = new TreeMap<String, Object>();
        fields.put("category", category);
        fields.put("content", content);
        fields.put("target", factId);
        fields.put("version", expectedVersion);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for a forget-by-ID operation.
     */
    String canonicalizeForgetByIdPayload(String factId, Long expectedVersion) {
        var fields = new TreeMap<String, Object>();
        fields.put("target", factId);
        fields.put("version", expectedVersion);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for a scope-change operation.
     * Includes expectedVersion — a different version means a different intent.
     */
    String canonicalizeScopeChangePayload(String factId, String newProjectId,
                                            Long expectedVersion) {
        var fields = new TreeMap<String, Object>();
        fields.put("scope", newProjectId);
        fields.put("target", factId);
        fields.put("version", expectedVersion);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for a batch-forget operation.
     * Fact IDs are sorted to ensure deterministic ordering.
     */
    String canonicalizeBatchForgetPayload(List<String> factIds) {
        List<String> sorted = new ArrayList<>(factIds);
        sorted.sort(null);
        var fields = new TreeMap<String, Object>();
        fields.put("targets", sorted);
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for a forget-by-scope operation.
     */
    String canonicalizeScopeForgetPayload(String projectId) {
        var fields = new TreeMap<String, Object>();
        fields.put("scope", projectId != null ? projectId : "global");
        return canonicalizePayload(fields);
    }

    /**
     * Canonical payload for an import confirmation operation.
     * Includes allowResurrection — it determines which entries get imported.
     */
    String canonicalizeImportPayload(String previewToken, boolean allowResurrection) {
        var fields = new TreeMap<String, Object>();
        fields.put("allowResurrection", allowResurrection);
        fields.put("previewToken", previewToken);
        return canonicalizePayload(fields);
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

    /**
     * Returns the set of project IDs that the user's active facts reference
     * but which the user can no longer access (revoked membership).
     */
    private Set<String> resolveInaccessibleProjectIds(String tenantId, String userId) {
        List<String> projectIds = repository.findDistinctProjectIds(tenantId, userId);
        if (projectIds == null || projectIds.isEmpty()) {
            return Set.of();
        }
        Set<String> inaccessible = new HashSet<>();
        for (String pid : projectIds) {
            if (!projectAccessPolicy.canAccess(tenantId, userId, pid)) {
                inaccessible.add(pid);
            }
        }
        return inaccessible;
    }

    /**
     * Returns the set of inaccessible project IDs across all facts (including
     * forgotten). Used for correction history authorization where forgotten
     * predecessors may still have corrections that disclose content.
     */
    private Set<String> resolveInaccessibleProjectIdsAll(String tenantId, String userId) {
        List<String> projectIds = repository.findDistinctProjectIdsAll(tenantId, userId);
        if (projectIds == null || projectIds.isEmpty()) {
            return Set.of();
        }
        Set<String> inaccessible = new HashSet<>();
        for (String pid : projectIds) {
            if (!projectAccessPolicy.canAccess(tenantId, userId, pid)) {
                inaccessible.add(pid);
            }
        }
        return inaccessible;
    }


    private void scheduleVectorIndexAfterCommit(UserFact fact) {
        long version = fact.getVersion();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            try {
                                vectorService.indexFact(fact, version);
                            } catch (Exception e) {
                                log.warn("Post-commit vector indexing failed for fact {}: {}",
                                        fact.getId(), e.getMessage());
                            }
                        }
                    });
        } else {
            vectorService.indexFact(fact, version);
        }
    }

    private void scheduleVectorRemoveAfterCommit(String factId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            try {
                                vectorService.removeFact(factId);
                            } catch (Exception e) {
                                log.warn("Post-commit vector removal failed for fact {}: {}",
                                        factId, e.getMessage());
                            }
                        }
                    });
        } else {
            vectorService.removeFact(factId);
        }
    }
}
