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

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Domain-level operation idempotency ledger for personal memory.
 *
 * <p>Ensures that the same domain intent (tenant + user + command + authoritative
 * source message + content + scope) produces the same outcome regardless of how
 * many tool call IDs are generated for it. This is distinct from the execution-level
 * {@code ToolExecutionLedger} which deduplicates on tool call ID.</p>
 *
 * <p>Participates in the caller's {@code @Transactional} boundary — domain-level
 * operation recording is atomic with the fact mutation.</p>
 */
@Service
public class MemoryOperationLedger {

    private static final Logger log = LoggerFactory.getLogger(MemoryOperationLedger.class);

    private final MemoryOperationLedgerRepository repository;
    private final MemoryModuleConfigResolver configResolver;

    @PersistenceContext
    private EntityManager entityManager;

    public MemoryOperationLedger(MemoryOperationLedgerRepository repository,
                                  MemoryModuleConfigResolver configResolver) {
        this.repository = repository;
        this.configResolver = configResolver;
    }

    /**
     * Stable domain identity for a memory operation.
     * {@code originType} distinguishes the derivation method.
     */
    public record OperationIdentity(
            String hash,
            String tenantId,
            String userId,
            String commandType,
            String sourceMessageId,
            String contentHash,
            String scopeKey,
            String originType,
            String toolCallId
    ) {
        /** Content-derived identity (backward compatible). */
        public OperationIdentity(String hash, String tenantId, String userId,
                                  String commandType, String sourceMessageId,
                                  String contentHash, String scopeKey) {
            this(hash, tenantId, userId, commandType, sourceMessageId,
                    contentHash, scopeKey, "CONTENT", null);
        }
    }

    /**
     * A previously recorded outcome for a domain operation.
     * {@code expiresAt} is the immutable expiry set at recording time.
     * {@code canonicalOutcome} holds structured JSON for replay-sufficient data.
     * {@code payloadHash} enables payload binding verification.
     */
    public record PriorOutcome(
            String outcome,
            String resultFactId,
            Instant createdAt,
            Instant expiresAt,
            String canonicalOutcome,
            String payloadHash
    ) {
        /** Backward-compatible constructor without canonical/payload fields. */
        public PriorOutcome(String outcome, String resultFactId,
                            Instant createdAt, Instant expiresAt) {
            this(outcome, resultFactId, createdAt, expiresAt, null, null);
        }
    }

    /**
     * Computes the deterministic identity hash for a memory operation.
     *
     * @param tenantId        tenant isolation key
     * @param userId          user isolation key
     * @param commandType     "REMEMBER" or "FORGET"
     * @param sourceMessageId the authoritative user message ID
     * @param content         the fact content (will be normalized and hashed)
     * @param projectId       project scope (nullable)
     * @return the operation identity including the SHA-256 hash
     */
    public OperationIdentity computeIdentity(
            String tenantId, String userId, String commandType,
            String sourceMessageId, String content, String projectId) {
        String contentHash = sha256(content.strip().toLowerCase(Locale.ROOT));
        String scopeKey = projectId != null ? projectId : "";
        String identityInput = tenantId + '\0' + userId + '\0'
                + commandType + '\0' + sourceMessageId + '\0'
                + contentHash + '\0' + scopeKey;
        String hash = sha256(identityInput);
        return new OperationIdentity(
                hash, tenantId, userId, commandType,
                sourceMessageId, contentHash, scopeKey);
    }

    /**
     * Computes identity derived from a tool call ID. This binds the operation
     * to the specific tool invocation rather than to content, enabling
     * idempotency across retries of the same tool call.
     *
     * @param commandType the logical operation type (e.g. "REMEMBER", "FORGET")
     */
    public OperationIdentity computeToolCallIdentity(
            String tenantId, String userId,
            String commandType, String toolCallId) {
        String identityInput = tenantId + '\0' + userId + "\0TOOL:" + toolCallId;
        String hash = sha256(identityInput);
        return new OperationIdentity(
                hash, tenantId, userId, commandType, null,
                null, "", "TOOL_CALL", toolCallId);
    }

    /**
     * Computes identity for a management API operation using a server-issued
     * operation token nonce. The nonce is the sole distinguishing factor —
     * the server guarantees uniqueness at issuance time.
     */
    public OperationIdentity computeManagementIdentity(
            String tenantId, String userId,
            String commandType, String tokenNonce) {
        String identityInput = tenantId + '\0' + userId + '\0'
                + commandType + "\0MGMT:" + tokenNonce;
        String hash = sha256(identityInput);
        return new OperationIdentity(
                hash, tenantId, userId, commandType, null,
                null, "", "MANAGEMENT", null);
    }

    /**
     * Looks up a previously recorded outcome for the given operation identity.
     */
    public Optional<PriorOutcome> findPriorOutcome(OperationIdentity identity) {
        return repository.findById(identity.hash())
                .map(e -> new PriorOutcome(
                        e.getOutcome(), e.getResultFactId(),
                        e.getCreatedAt(), e.getExpiresAt(),
                        e.getCanonicalOutcome(), e.getPayloadHash()));
    }

    /**
     * Checks if a prior outcome has expired using its persisted {@code expiresAt},
     * not the current configuration. This ensures config changes do not
     * retroactively extend or shorten existing entries.
     */
    public boolean isExpired(PriorOutcome prior) {
        return prior.expiresAt() != null && Instant.now().isAfter(prior.expiresAt());
    }

    /**
     * Records an immutable outcome inside the fact mutation transaction.
     * Callers serialize by owner and recheck the ledger before mutating.
     * An unexpected uniqueness conflict aborts the transaction; it must
     * never replace a previous outcome or be swallowed after a failed write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PriorOutcome recordOutcome(OperationIdentity identity,
                                       String outcome, String resultFactId) {
        return recordOutcome(identity, outcome, resultFactId, null, null);
    }

    /**
     * Records an immutable outcome with canonical outcome data and payload binding.
     *
     * @param canonicalOutcome structured JSON sufficient to replay the outcome
     * @param payloadHash      SHA-256 of the request payload for binding verification
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PriorOutcome recordOutcome(OperationIdentity identity,
                                       String outcome, String resultFactId,
                                       String canonicalOutcome,
                                       String payloadHash) {
        var prior = findPriorOutcome(identity);
        if (prior.isPresent()) {
            return prior.get();
        }
        var entry = new MemoryOperationLedgerEntry(
                identity.hash(), identity.tenantId(), identity.userId(),
                identity.commandType(), identity.sourceMessageId(),
                identity.contentHash(), identity.scopeKey(),
                outcome, resultFactId);
        entry.setToolCallId(identity.toolCallId());
        entry.setOriginType(identity.originType() != null ? identity.originType() : "CONTENT");
        entry.setCanonicalOutcome(canonicalOutcome);
        entry.setPayloadHash(payloadHash);
        long validitySeconds = resolveIdentityValiditySeconds(identity.tenantId());
        entry.setExpiresAt(Instant.now().plusSeconds(validitySeconds));
        entityManager.persist(entry);
        return new PriorOutcome(outcome, resultFactId, entry.getCreatedAt(),
                entry.getExpiresAt(), canonicalOutcome, payloadHash);
    }

    /**
     * Verifies that a replay request carries the same payload as the original.
     * Returns an error message if the hashes differ, empty if binding passes.
     */
    /**
     * Verifies that a replay request carries the same payload as the original.
     * Strict binding: a replay must carry a hash if the original did.
     * Legacy entries without payload hash are allowed with a warning.
     */
    public Optional<String> verifyPayloadBinding(PriorOutcome prior,
                                                  String currentPayloadHash) {
        if (prior.payloadHash() != null && currentPayloadHash == null) {
            return Optional.of(
                    "Payload binding required: original operation was bound to a payload");
        }
        if (prior.payloadHash() == null) {
            if (currentPayloadHash != null) {
                log.warn("Legacy ledger entry without payload hash — allowing replay");
            }
            return Optional.empty();
        }
        if (!prior.payloadHash().equals(currentPayloadHash)) {
            return Optional.of(
                    "Payload mismatch: operation token was bound to a different request");
        }
        return Optional.empty();
    }

    /**
     * Computes a SHA-256 hash of arbitrary payload content for binding.
     */
    public static String computePayloadHash(String payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        return sha256(payload);
    }

    /**
     * Transitions expired non-tombstone entries to tombstone state.
     * Tombstones prevent identity reuse during the retention window.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int transitionToTombstones(String tenantId) {
        var expired = repository.findByTenantIdAndTombstoneFalseAndExpiresAtBefore(
                tenantId, Instant.now());
        if (expired.isEmpty()) {
            return 0;
        }
        for (var entry : expired) {
            long tombstoneRetention = resolveTombstoneRetentionSeconds(tenantId);
            entry.setTombstone(true);
            entry.setTombstoneExpiresAt(Instant.now().plusSeconds(tombstoneRetention));
            // Clear sensitive data — identity hash continues to prevent reuse.
            entry.setCanonicalOutcome(null);
            entry.setPayloadHash(null);
        }
        repository.saveAll(expired);
        return expired.size();
    }

    /**
     * Purges tombstone entries past their retention period.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int purgeTombstones(String tenantId) {
        return repository.deleteByTenantIdAndTombstoneTrueAndTombstoneExpiresAtBefore(
                tenantId, Instant.now());
    }

    private long resolveTombstoneRetentionSeconds(String tenantId) {
        try {
            return configResolver.resolve(tenantId).tombstoneRetentionPeriodSeconds();
        } catch (Exception e) {
            return 300L;
        }
    }

    private long resolveIdentityValiditySeconds(String tenantId) {
        try {
            return configResolver.resolve(tenantId).identityValidityPeriodSeconds();
        } catch (Exception e) {
            return 300L;
        }
    }

    static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
