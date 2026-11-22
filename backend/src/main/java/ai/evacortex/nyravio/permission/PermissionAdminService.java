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
package ai.evacortex.nyravio.permission;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.group.GroupRepository;
import ai.evacortex.nyravio.identity.UserRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class PermissionAdminService {

    private static final Logger log = LoggerFactory.getLogger(PermissionAdminService.class);

    private final PermissionGrantRepository grantRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final GroupRepository groupRepository;
    private final PermissionService permissionService;
    private final AuditService auditService;

    public PermissionAdminService(PermissionGrantRepository grantRepository,
                                  GroupMemberRepository groupMemberRepository,
                                  UserRepository userRepository,
                                  GroupRepository groupRepository,
                                  PermissionService permissionService,
                                  AuditService auditService) {
        this.grantRepository = grantRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.groupRepository = groupRepository;
        this.permissionService = permissionService;
        this.auditService = auditService;
    }

    @Transactional
    public PermissionGrant grantPermission(String tenantId, GranteeType granteeType,
                                            String granteeId, Permission permission,
                                            GrantType grantType, String actorId) {
        if (granteeType == GranteeType.GROUP && grantType == GrantType.DENY) {
            throw new IllegalArgumentException(
                    "Group-level DENY is not permitted; group membership is additive only");
        }

        validateGranteeBelongsToTenant(tenantId, granteeType, granteeId);

        Optional<PermissionGrant> existing = grantRepository
                .findByTenantIdAndGranteeTypeAndGranteeIdAndPermission(
                        tenantId, granteeType, granteeId, permission);

        PermissionGrant grant;
        if (existing.isPresent()) {
            grant = existing.get();
            grant.setGrantType(grantType);
            grant = grantRepository.save(grant);
        } else {
            grant = new PermissionGrant(tenantId, granteeType, granteeId, permission, grantType);
            try {
                grant = grantRepository.save(grant);
            } catch (DataIntegrityViolationException e) {
                grant = grantRepository
                        .findByTenantIdAndGranteeTypeAndGranteeIdAndPermission(
                                tenantId, granteeType, granteeId, permission)
                        .orElseThrow(() -> e);
                grant.setGrantType(grantType);
                grant = grantRepository.save(grant);
            }
        }

        invalidateCacheForGrantee(tenantId, granteeType, granteeId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ASSIGNED,
                        AuditResourceType.PERMISSION)
                .actorId(actorId)
                .resourceId(grant.getId())
                .details("{\"granteeType\":\"" + escapeJson(granteeType.name())
                        + "\",\"granteeId\":\"" + escapeJson(granteeId)
                        + "\",\"permission\":\"" + permission.name()
                        + "\",\"grantType\":\"" + grantType.name() + "\"}")
                .build());

        log.info("Permission {} {} to {} {} (tenant={})",
                grantType, permission, granteeType, granteeId, tenantId);
        return grant;
    }

    @Transactional
    public void revokePermission(String id, String tenantId, String actorId) {
        PermissionGrant grant = grantRepository.findById(id)
                .filter(g -> g.getTenantId().equals(tenantId))
                .orElseThrow(PermissionGrantNotFoundException::new);

        grantRepository.delete(grant);
        invalidateCacheForGrantee(tenantId, grant.getGranteeType(), grant.getGranteeId());

        auditService.record(AuditEntry.builder(tenantId, AuditAction.REVOKED,
                        AuditResourceType.PERMISSION)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"granteeType\":\"" + grant.getGranteeType().name()
                        + "\",\"granteeId\":\"" + escapeJson(grant.getGranteeId())
                        + "\",\"permission\":\"" + grant.getPermission().name() + "\"}")
                .build());

        log.info("Permission {} revoked from {} {} (tenant={})",
                grant.getPermission(), grant.getGranteeType(), grant.getGranteeId(), tenantId);
    }

    public List<PermissionGrant> listGrants(String tenantId, GranteeType granteeType,
                                             String granteeId) {
        return grantRepository.findAllByTenantIdAndGranteeTypeAndGranteeId(
                tenantId, granteeType, granteeId);
    }

    public Set<Permission> getEffective(String tenantId, String userId) {
        return permissionService.getEffective(tenantId, userId);
    }

    @Transactional
    public void deleteGrantsForGrantee(String tenantId, GranteeType granteeType,
                                        String granteeId) {
        grantRepository.deleteAllByTenantIdAndGranteeTypeAndGranteeId(
                tenantId, granteeType, granteeId);
        invalidateCacheForGrantee(tenantId, granteeType, granteeId);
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

    private void validateGranteeBelongsToTenant(String tenantId, GranteeType granteeType,
                                                String granteeId) {
        if (granteeType == GranteeType.USER) {
            userRepository.findById(granteeId)
                    .filter(u -> u.getTenantId().equals(tenantId))
                    .orElseThrow(() -> new EntityNotFoundException("User", granteeId));
        } else if (granteeType == GranteeType.GROUP) {
            groupRepository.findByIdAndTenantId(granteeId, tenantId)
                    .orElseThrow(() -> new EntityNotFoundException("Group", granteeId));
        }
    }

    /**
     * Capture affected user IDs while still inside the transaction,
     * then schedule actual cache eviction for afterCommit so that
     * concurrent readers never re-cache stale (uncommitted) data.
     */
    private void invalidateCacheForGrantee(String tenantId, GranteeType granteeType,
                                            String granteeId) {
        if (granteeType == GranteeType.USER) {
            scheduleAfterCommit(() -> permissionService.invalidate(tenantId, granteeId));
        } else if (granteeType == GranteeType.GROUP) {
            List<String> memberUserIds = groupMemberRepository.findAllUserIdsByGroupId(granteeId);
            scheduleAfterCommit(() -> {
                for (String userId : memberUserIds) {
                    permissionService.invalidate(tenantId, userId);
                }
            });
        }
    }

    private void scheduleAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            action.run();
                        }
                    });
        } else {
            action.run();
        }
    }
}
