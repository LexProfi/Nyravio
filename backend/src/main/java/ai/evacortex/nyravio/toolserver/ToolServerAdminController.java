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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/tool-servers")
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class ToolServerAdminController {

    private final ToolServerAdminService adminService;

    public ToolServerAdminController(
            ToolServerAdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping
    public ResponseEntity<List<ToolServerResponse>> list(
            HttpServletRequest request) {
        requireClaims(request);
        List<ToolServerResponse> responses =
                adminService.listServers().stream()
                        .map(ToolServerResponse::from)
                        .toList();
        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ToolServerResponse> get(
            @PathVariable String id,
            HttpServletRequest request) {
        requireClaims(request);
        ToolServerConnection conn = adminService.getServer(id);
        return ResponseEntity.ok(ToolServerResponse.from(conn));
    }

    @PostMapping
    public ResponseEntity<ToolServerResponse> create(
            @Valid @RequestBody ToolServerRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ToolServerConnection created = adminService.createServer(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ToolServerResponse.from(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ToolServerResponse> update(
            @PathVariable String id,
            @Valid @RequestBody ToolServerRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ToolServerConnection updated = adminService.updateServer(
                claims.tenantId(), claims.subject(), id, body);
        return ResponseEntity.ok(ToolServerResponse.from(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        adminService.deleteServer(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<ConnectionVerifyResponse> verify(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ConnectionVerifyResponse result =
                adminService.verifyConnection(
                        claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{id}/discover")
    public ResponseEntity<ToolDiscoveryResponse> discover(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ToolDiscoveryResponse result = adminService.discoverTools(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{id}/health")
    public ResponseEntity<HealthCheckResponse> getHealth(
            @PathVariable String id,
            HttpServletRequest request) {
        requireClaims(request);
        HealthCheckResponse result = adminService.getHealth(id);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{id}/health/check")
    public ResponseEntity<HealthCheckResponse> checkHealth(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        HealthCheckResponse result = adminService.checkHealth(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(result);
    }

    private static TokenClaims requireClaims(
            HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute(
                "tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException(
                    "Authentication required");
        }
        return claims;
    }
}
