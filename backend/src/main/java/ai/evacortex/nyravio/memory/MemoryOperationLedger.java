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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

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

    public MemoryOperationLedger(MemoryOperationLedgerRepository repository) {
        this.repository = repository;
    }

    /**
     * Stable domain identity for a memory operation.
     */
    public record OperationIdentity(
            String hash,
            String tenantId,
            String userId,
            String commandType,
            String sourceMessageId,
            String contentHash,
            String scopeKey
    ) {}

    /**
     * A previously recorded outcome for a domain operation.
     */
    public record PriorOutcome(
            String outcome,
            String resultFactId,
            Instant createdAt
    ) {}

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
     * Looks up a previously recorded outcome for the given operation identity.
     */
    public Optional<PriorOutcome> findPriorOutcome(OperationIdentity identity) {
        return repository.findById(identity.hash())
                .map(e -> new PriorOutcome(
                        e.getOutcome(), e.getResultFactId(), e.getCreatedAt()));
    }

    /**
     * Records the outcome of a domain operation. If a concurrent insert wins
     * the race, the existing record is returned instead.
     */
    public PriorOutcome recordOutcome(OperationIdentity identity,
                                       String outcome, String resultFactId) {
        var entry = new MemoryOperationLedgerEntry(
                identity.hash(), identity.tenantId(), identity.userId(),
                identity.commandType(), identity.sourceMessageId(),
                identity.contentHash(), identity.scopeKey(),
                outcome, resultFactId);
        try {
            repository.save(entry);
            return new PriorOutcome(outcome, resultFactId, entry.getCreatedAt());
        } catch (DataIntegrityViolationException e) {
            log.debug("Domain operation already recorded: {}", identity.hash());
            return repository.findById(identity.hash())
                    .map(existing -> new PriorOutcome(
                            existing.getOutcome(), existing.getResultFactId(),
                            existing.getCreatedAt()))
                    .orElseThrow(() -> new IllegalStateException(
                            "Conflict on insert but entry not found: "
                                    + identity.hash()));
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
