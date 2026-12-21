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
package ai.evacortex.nyravio.account;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.AccountLockoutService;
import ai.evacortex.nyravio.identity.PasswordPolicyException;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.SecurityEpochCacheService;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountSecurityService {
    sealed interface Result permits Changed, Denied, Invalid {}
    record Changed() implements Result {}
    record Denied() implements Result {}
    record Invalid(String reason) implements Result {}

    private final UserRepository users;
    private final PasswordService passwords;
    private final AccountLockoutService lockout;
    private final AuditService audit;
    private final SessionService sessions;
    private final SecurityEpochCacheService epochs;

    AccountSecurityService(UserRepository users, PasswordService passwords, AccountLockoutService lockout,
                           AuditService audit, SessionService sessions, SecurityEpochCacheService epochs) {
        this.users = users;
        this.passwords = passwords;
        this.lockout = lockout;
        this.audit = audit;
        this.sessions = sessions;
        this.epochs = epochs;
    }

    @Transactional
    public Result changePassword(TokenClaims claims, ChangePasswordRequest request, String address) {
        User user = account(claims);
        if (user == null || lockout.isLocked(user)) return new Denied();
        if (!passwords.verify(request.currentPassword(), user.getPasswordHash())) {
            lockout.recordFailedAttempt(user);
            users.save(user);
            return new Invalid("Current password is incorrect");
        }
        // Correct proof resets the counter even when the replacement violates policy.
        lockout.resetOnSuccess(user);
        try {
            user.setPasswordHash(passwords.hash(request.newPassword()));
        } catch (PasswordPolicyException rejected) {
            return new Invalid(rejected.getMessage());
        }
        invalidate(user);
        audit.record(AuditEntry.builder(claims.tenantId(), AuditAction.PASSWORD_CHANGED, AuditResourceType.USER)
                .actorId(claims.subject()).resourceId(claims.subject()).sourceAddress(address).build());
        return new Changed();
    }

    @Transactional
    public Result deleteAccount(TokenClaims claims, String password) {
        User user = account(claims);
        if (user == null) return new Denied();
        if (!passwords.verify(password, user.getPasswordHash())) return new Invalid("Incorrect password");
        user.setEnabled(false);
        invalidate(user);
        audit.record(AuditEntry.builder(claims.tenantId(), AuditAction.DELETED, AuditResourceType.USER)
                .actorId(claims.subject()).resourceId(claims.subject())
                .details("{\"action\":\"account_deletion_requested\"}").build());
        return new Changed();
    }

    private User account(TokenClaims claims) {
        return users.findById(claims.subject()).filter(user -> claims.tenantId().equals(user.getTenantId())).orElse(null);
    }

    private void invalidate(User user) {
        users.save(user);
        users.incrementSecurityEpoch(user.getId());
        epochs.evictAfterCommit(user.getId());
        sessions.revokeAllForUser(user.getId(), user.getTenantId());
    }
}
