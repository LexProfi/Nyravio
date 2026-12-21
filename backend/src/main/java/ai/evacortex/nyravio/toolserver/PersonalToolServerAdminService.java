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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.TokenClaims;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
class PersonalToolServerAdminService {
    record Statistics(long totalServers, long totalTrustPreferences) {}

    private final PersonalToolServerConfigService configService;
    private final PersonalToolServerRepository serverRepository;
    private final ToolTrustPreferenceRepository trustRepository;
    private final AuditService auditService;

    PersonalToolServerAdminService(
            PersonalToolServerConfigService configService,
            PersonalToolServerRepository serverRepository,
            ToolTrustPreferenceRepository trustRepository,
            AuditService auditService) {
        this.configService = configService;
        this.serverRepository = serverRepository;
        this.trustRepository = trustRepository;
        this.auditService = auditService;
    }

    Optional<Statistics> statistics(String tenantId) {
        if (!configService.isAdminAuditVisible()) return Optional.empty();
        return Optional.of(new Statistics(
                serverRepository.countByTenantId(tenantId),
                trustRepository.countByTenantId(tenantId)));
    }

    Optional<List<PersonalToolServerResponse>> userServers(TokenClaims claims, String userId) {
        if (!configService.isComplianceVisible()) return Optional.empty();

        List<PersonalToolServerResponse> servers =
                serverRepository
                        .findByTenantIdAndUserIdOrderByCreatedAtAsc(
                                claims.tenantId(), userId,
                                PageRequest.of(0, 200))
                        .stream()
                        .map(PersonalToolServerResponse::from)
                        .toList();

        auditService.record(AuditEntry.builder(
                        claims.tenantId(),
                        AuditAction.PERSONAL_TOOL_ADMIN_VIEWED,
                        AuditResourceType.PERSONAL_TOOL_SERVER)
                .actorId(claims.subject())
                .resourceId(userId)
                .build());

        return Optional.of(servers);
    }
}
