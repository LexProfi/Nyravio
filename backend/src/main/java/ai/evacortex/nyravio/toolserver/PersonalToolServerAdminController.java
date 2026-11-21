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
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/personal-tool-servers")
public class PersonalToolServerAdminController {

    private final PersonalToolServerConfigService configService;
    private final PersonalToolServerRepository serverRepository;
    private final ToolTrustPreferenceRepository trustRepository;
    private final AuditService auditService;

    public PersonalToolServerAdminController(
            PersonalToolServerConfigService configService,
            PersonalToolServerRepository serverRepository,
            ToolTrustPreferenceRepository trustRepository,
            AuditService auditService) {
        this.configService = configService;
        this.serverRepository = serverRepository;
        this.trustRepository = trustRepository;
        this.auditService = auditService;
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats(
            HttpServletRequest request) {

        TokenClaims claims = requireAdmin(request);

        if (!configService.isAdminAuditVisible()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .build();
        }

        // Compliance statistics must never aggregate other tenants.
        long totalServers = serverRepository.countByTenantId(claims.tenantId());
        long totalTrustPrefs = trustRepository.countByTenantId(
                claims.tenantId());

        return ResponseEntity.ok(Map.of(
                "totalServers", totalServers,
                "totalTrustPreferences", totalTrustPrefs));
    }

    @GetMapping("/users/{userId}")
    public ResponseEntity<List<PersonalToolServerResponse>>
            userServers(
                    @PathVariable String userId,
                    HttpServletRequest request) {

        TokenClaims claims = requireAdmin(request);

        if (!configService.isComplianceVisible()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .build();
        }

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

        return ResponseEntity.ok(servers);
    }

    private static TokenClaims requireAdmin(
            HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute(
                "tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException(
                    "Authentication required");
        }
        if (claims.role() != Role.ADMIN
                && claims.role() != Role.SYSTEM_ADMIN) {
            throw new org.springframework.web.server
                    .ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Admin access required");
        }
        return claims;
    }
}
