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
import ai.evacortex.nyravio.group.GroupMemberRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PermissionAdminService {

    private static final Logger log = LoggerFactory.getLogger(PermissionAdminService.class);

    private final PermissionGrantRepository grantRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final PermissionService permissionService;
    private final AuditService auditService;

    public PermissionAdminService(PermissionGrantRepository grantRepository,
                                  GroupMemberRepository groupMemberRepository,
                                  PermissionService permissionService,
                                  AuditService auditService) {
        this.grantRepository = grantRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.permissionService = permissionService;
        this.auditService = auditService;
    }

    @Transactional
    public PermissionGrant grantPermission(String tenantId, GranteeType granteeType,
                                            String granteeId, Permission permission,
                                            GrantType grantType, String actorId) {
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
            grant = grantRepository.save(grant);
        }

        invalidateCacheForGrantee(tenantId, granteeType, granteeId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ASSIGNED,
                        AuditResourceType.PERMISSION)
                .actorId(actorId)
                .resourceId(grant.getId())
                .details("{\"granteeType\":\"" + granteeType
                        + "\",\"granteeId\":\"" + granteeId
                        + "\",\"permission\":\"" + permission
                        + "\",\"grantType\":\"" + grantType + "\"}")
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
                .details("{\"granteeType\":\"" + grant.getGranteeType()
                        + "\",\"granteeId\":\"" + grant.getGranteeId()
                        + "\",\"permission\":\"" + grant.getPermission() + "\"}")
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

    private void invalidateCacheForGrantee(String tenantId, GranteeType granteeType,
                                            String granteeId) {
        if (granteeType == GranteeType.USER) {
            permissionService.invalidate(tenantId, granteeId);
        } else if (granteeType == GranteeType.GROUP) {
            List<String> memberUserIds = groupMemberRepository.findAllByGroupId(granteeId)
                    .stream()
                    .map(m -> m.getUserId())
                    .toList();
            for (String userId : memberUserIds) {
                permissionService.invalidate(tenantId, userId);
            }
        }
    }
}
