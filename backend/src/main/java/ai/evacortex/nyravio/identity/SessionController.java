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
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/sessions")
public class SessionController {

    private final SessionService sessionService;
    private final AuditService auditService;

    public SessionController(SessionService sessionService, AuditService auditService) {
        this.sessionService = sessionService;
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<List<SessionResponse>> listSessions(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        List<SessionResponse> sessions = sessionService.listActiveSessions(
                claims.subject(), claims.tenantId(), claims.jti());
        return ResponseEntity.ok(sessions);
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Void> revokeSession(@PathVariable String sessionId,
                                              HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        sessionService.revokeSession(sessionId, claims.subject(), claims.tenantId());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.SESSION_REVOKED,
                        AuditResourceType.SESSION)
                .actorId(claims.subject())
                .resourceId(sessionId)
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> revokeAllOtherSessions(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        sessionService.findCurrentSessionId(claims.jti(), claims.tenantId())
                .ifPresent(currentId -> {
                    sessionService.revokeAllExcept(claims.subject(), claims.tenantId(), currentId);
                    auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.SESSION_REVOKED,
                                    AuditResourceType.SESSION)
                            .actorId(claims.subject())
                            .sourceAddress(request.getRemoteAddr())
                            .details("{\"scope\":\"all_other\"}")
                            .build());
                });

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
