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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/federation/providers")
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class FederationAdminController {

    private final FederationProviderService providerService;
    private final AuditService auditService;

    public FederationAdminController(FederationProviderService providerService,
                                     AuditService auditService) {
        this.providerService = providerService;
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<List<FederationProviderResponse>> list(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean saml = providerService.isEnterpriseEnabled(claims.tenantId());
        List<FederationProviderResponse> responses = providerService
                .listProviders(claims.tenantId())
                .stream()
                .filter(p -> saml || p.getProtocol() == FederationProtocol.OIDC)
                .map(FederationProviderResponse::from)
                .toList();
        return ResponseEntity.ok().header("X-Saml-Enabled", Boolean.toString(saml)).body(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<FederationProviderResponse> get(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FederationProvider provider = providerService.getProvider(id, claims.tenantId());
        return ResponseEntity.ok(FederationProviderResponse.from(provider));
    }

    @PostMapping
    public ResponseEntity<FederationProviderResponse> create(
            @Valid @RequestBody FederationProviderRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FederationProvider provider = providerService.createProvider(claims.tenantId(), body);

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.CREATED,
                        AuditResourceType.FEDERATION_PROVIDER)
                .actorId(claims.subject())
                .resourceId(provider.getId())
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(FederationProviderResponse.from(provider));
    }

    @PutMapping("/{id}")
    public ResponseEntity<FederationProviderResponse> update(
            @PathVariable String id,
            @Valid @RequestBody FederationProviderRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FederationProvider provider = providerService.updateProvider(id, claims.tenantId(), body);

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.UPDATED,
                        AuditResourceType.FEDERATION_PROVIDER)
                .actorId(claims.subject())
                .resourceId(provider.getId())
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.ok(FederationProviderResponse.from(provider));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        providerService.deleteProvider(id, claims.tenantId());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DELETED,
                        AuditResourceType.FEDERATION_PROVIDER)
                .actorId(claims.subject())
                .resourceId(id)
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
