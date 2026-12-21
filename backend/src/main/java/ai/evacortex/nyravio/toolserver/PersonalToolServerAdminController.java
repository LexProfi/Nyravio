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

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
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

    private final PersonalToolServerAdminService service;

    PersonalToolServerAdminController(PersonalToolServerAdminService service) {
        this.service = service;
    }

    @GetMapping("/stats")
    public ResponseEntity<PersonalToolServerAdminService.Statistics> stats(HttpServletRequest request) {
        return service.statistics(requireAdmin(request).tenantId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN).build());
    }

    @GetMapping("/users/{userId}")
    public ResponseEntity<List<PersonalToolServerResponse>> userServers(
            @PathVariable String userId, HttpServletRequest request) {
        return service.userServers(requireAdmin(request), userId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN).build());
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
