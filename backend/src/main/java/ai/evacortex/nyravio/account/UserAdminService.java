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
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.identity.AccountLockoutService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SecurityEpochCacheService;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.permission.PermissionService;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class UserAdminService {

    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final AccountLockoutService lockoutService;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final SecurityEpochCacheService epochCache;

    public UserAdminService(UserRepository userRepository,
                            SessionService sessionService,
                            AccountLockoutService lockoutService,
                            AuditService auditService,
                            PermissionService permissionService,
                            SecurityEpochCacheService epochCache) {
        this.userRepository = userRepository;
        this.sessionService = sessionService;
        this.lockoutService = lockoutService;
        this.auditService = auditService;
        this.permissionService = permissionService;
        this.epochCache = epochCache;
    }

    public Page<UserAdminResponse> listUsers(String tenantId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("createdAt").descending());
        return userRepository.findAllByTenantId(tenantId, pageable)
                .map(UserAdminResponse::from);
    }

    public Optional<UserAdminResponse> getUser(String tenantId, String userId) {
        return userRepository.findById(userId)
                .filter(u -> u.getTenantId().equals(tenantId))
                .map(UserAdminResponse::from);
    }

    @Transactional
    public UserAdminResponse updateUser(String tenantId, String userId,
                                        UpdateUserAdminRequest request, String actorId) {
        User user = findTenantUser(tenantId, userId);

        boolean roleChanged = false;
        Role oldRole = user.getRole();

        if (request.displayName() != null && !request.displayName().isBlank()) {
            user.setDisplayName(request.displayName().trim());
        }

        if (request.role() != null && request.role() != oldRole) {
            guardLastAdmin(tenantId, user, request.role());
            user.setRole(request.role());
            roleChanged = true;
        }

        userRepository.save(user);

        if (roleChanged) {
            userRepository.incrementSecurityEpoch(userId);
            epochCache.evictAfterCommit(userId);
            invalidatePermissionAfterCommit(tenantId, userId);
            sessionService.revokeAllForUser(userId, tenantId);
            auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED, AuditResourceType.USER)
                    .actorId(actorId)
                    .resourceId(userId)
                    .details("{\"oldRole\":\"" + oldRole + "\",\"newRole\":\"" + request.role() + "\"}")
                    .build());
        } else {
            auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED, AuditResourceType.USER)
                    .actorId(actorId)
                    .resourceId(userId)
                    .build());
        }

        return UserAdminResponse.from(user);
    }

    @Transactional
    public void disableUser(String tenantId, String userId, String actorId) {
        User user = findTenantUser(tenantId, userId);

        if (!user.isEnabled()) {
            throw new ConflictException("User is already disabled");
        }

        if (userId.equals(actorId)) {
            throw new ForbiddenOperationException("Cannot disable your own account");
        }

        guardLastAdmin(tenantId, user, null);

        user.setEnabled(false);
        userRepository.save(user);

        userRepository.incrementSecurityEpoch(userId);
        epochCache.evictAfterCommit(userId);
        invalidatePermissionAfterCommit(tenantId, userId);
        sessionService.revokeAllForUser(userId, tenantId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.DISABLED, AuditResourceType.USER)
                .actorId(actorId)
                .resourceId(userId)
                .build());
    }

    @Transactional
    public void enableUser(String tenantId, String userId, String actorId) {
        User user = findTenantUser(tenantId, userId);

        if (user.isEnabled()) {
            throw new ConflictException("User is already enabled");
        }

        // Revoke any sessions that may exist from before the account was disabled,
        // and increment the security epoch to invalidate any cached tokens.
        sessionService.revokeAllForUser(userId, tenantId);
        userRepository.incrementSecurityEpoch(userId);
        epochCache.evictAfterCommit(userId);

        user.setEnabled(true);
        userRepository.save(user);

        invalidatePermissionAfterCommit(tenantId, userId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ENABLED, AuditResourceType.USER)
                .actorId(actorId)
                .resourceId(userId)
                .build());
    }

    @Transactional
    public void unlockUser(String tenantId, String userId, String actorId) {
        User user = findTenantUser(tenantId, userId);

        lockoutService.adminUnlock(user);
        userRepository.save(user);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ACCOUNT_UNLOCKED, AuditResourceType.USER)
                .actorId(actorId)
                .resourceId(userId)
                .build());
    }

    /**
     * Defers permission cache invalidation to after the transaction commits,
     * preventing other threads from re-reading stale (pre-commit) DB state
     * into the cache while the transaction is still in-flight.
     */
    private void invalidatePermissionAfterCommit(String tenantId, String userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                permissionService.invalidate(tenantId, userId);
            }
        });
    }

    private User findTenantUser(String tenantId, String userId) {
        return userRepository.findById(userId)
                .filter(u -> u.getTenantId().equals(tenantId))
                .orElseThrow(() -> new EntityNotFoundException("User", userId));
    }

    /**
     * Prevents demoting or disabling the last admin/system_admin in a tenant.
     * Called before role changes (newRole != null) and before disabling (newRole == null).
     */
    private void guardLastAdmin(String tenantId, User user, Role newRole) {
        if (user.getRole() != Role.ADMIN && user.getRole() != Role.SYSTEM_ADMIN) {
            return;
        }

        if (newRole != null && (newRole == Role.ADMIN || newRole == Role.SYSTEM_ADMIN)) {
            return;
        }

        long adminCount = userRepository.countByTenantIdAndRole(tenantId, Role.ADMIN)
                + userRepository.countByTenantIdAndRole(tenantId, Role.SYSTEM_ADMIN);

        if (adminCount <= 1) {
            throw new ForbiddenOperationException("Cannot demote or disable the last administrator");
        }
    }
}
