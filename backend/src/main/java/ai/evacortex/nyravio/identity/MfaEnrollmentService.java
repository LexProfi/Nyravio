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
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
class MfaEnrollmentService {
    enum Status { SUCCESS, UNAUTHORIZED, ALREADY_ENROLLED, NOT_ENROLLED }

    record Result<T>(Status status, T value) {
        @Override public String toString() { return status.name(); }
    }

    private static final Logger log = LoggerFactory.getLogger(MfaEnrollmentService.class);

    private final MfaService mfaService;
    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final SecurityEpochCacheService epochCache;
    private final AuditService auditService;

    MfaEnrollmentService(MfaService mfaService, UserRepository userRepository,
                         SessionService sessionService, SecurityEpochCacheService epochCache,
                         AuditService auditService) {
        this.mfaService = mfaService;
        this.userRepository = userRepository;
        this.sessionService = sessionService;
        this.epochCache = epochCache;
        this.auditService = auditService;
    }

    @Transactional
    public Result<MfaEnrollResponse> enroll(TokenClaims claims) {
        User user = account(claims);
        if (user == null) return new Result<>(Status.UNAUTHORIZED, null);
        if (user.isMfaEnabled()) return new Result<>(Status.ALREADY_ENROLLED, null);

        var enrollment = mfaService.startEnrollment(user);
        log.info("MFA enrollment started (userId={})", user.getId());
        return new Result<>(Status.SUCCESS, enrollment);
    }

    @Transactional
    public Result<List<String>> verifyEnrollment(TokenClaims claims, String totpCode, String sourceAddress) {
        User user = account(claims);
        if (user == null) return new Result<>(Status.UNAUTHORIZED, null);

        var codes = mfaService.confirmEnrollment(user, totpCode);
        if (codes == null) return new Result<>(Status.UNAUTHORIZED, null);

        userRepository.incrementSecurityEpoch(user.getId());
        evictEpochCacheAfterCommit(user.getId());
        sessionService.revokeAllForUser(user.getId(), claims.tenantId());
        audit(user, AuditAction.MFA_ENROLLED, sourceAddress);
        log.info("MFA enrollment confirmed (userId={})", user.getId());
        return new Result<>(Status.SUCCESS, codes);
    }

    @Transactional
    public Result<List<String>> regenerateRecoveryCodes(TokenClaims claims, String sourceAddress) {
        User user = account(claims);
        if (user == null) return new Result<>(Status.UNAUTHORIZED, null);
        if (!user.isMfaEnabled()) return new Result<>(Status.NOT_ENROLLED, null);

        var codes = mfaService.regenerateRecoveryCodes(user);
        audit(user, AuditAction.RECOVERY_CODES_REGENERATED, sourceAddress);
        log.info("Recovery codes regenerated (userId={})", user.getId());
        return new Result<>(Status.SUCCESS, codes);
    }

    private User account(TokenClaims claims) {
        return userRepository.findById(claims.subject())
                .filter(user -> claims.tenantId().equals(user.getTenantId()))
                .orElse(null);
    }

    private void audit(User user, AuditAction action, String sourceAddress) {
        auditService.record(AuditEntry.builder(user.getTenantId(), action, AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());
    }

    private void evictEpochCacheAfterCommit(String userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    epochCache.evict(userId);
                }
            });
        } else {
            epochCache.evict(userId);
        }
    }
}
