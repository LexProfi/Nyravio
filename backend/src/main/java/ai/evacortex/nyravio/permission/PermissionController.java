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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/permissions")
public class PermissionController {

    private final PermissionAdminService adminService;

    public PermissionController(PermissionAdminService adminService) {
        this.adminService = adminService;
    }

    @PostMapping("/grants")
    @PreAuthorize("@perm.has(authentication, 'TENANT_ADMIN')")
    public ResponseEntity<PermissionGrantResponse> grant(
            @Valid @RequestBody PermissionGrantRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        PermissionGrant grant = adminService.grantPermission(
                claims.tenantId(), body.granteeType(), body.granteeId(),
                body.permission(), body.grantType(), claims.subject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PermissionGrantResponse.from(grant));
    }

    @DeleteMapping("/grants/{id}")
    @PreAuthorize("@perm.has(authentication, 'TENANT_ADMIN')")
    public ResponseEntity<Void> revoke(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        adminService.revokePermission(id, claims.tenantId(), claims.subject());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/grants")
    @PreAuthorize("@perm.has(authentication, 'TENANT_ADMIN')")
    public ResponseEntity<List<PermissionGrantResponse>> listGrants(
            @RequestParam GranteeType granteeType,
            @RequestParam String granteeId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<PermissionGrantResponse> responses = adminService
                .listGrants(claims.tenantId(), granteeType, granteeId)
                .stream()
                .map(PermissionGrantResponse::from)
                .toList();
        return ResponseEntity.ok(responses);
    }

    @GetMapping("/effective/me")
    public ResponseEntity<EffectivePermissionsResponse> effectiveMe(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Set<Permission> effective = adminService.getEffective(
                claims.tenantId(), claims.subject());
        List<Permission> sorted = new ArrayList<>(effective);
        Collections.sort(sorted);
        return ResponseEntity.ok(new EffectivePermissionsResponse(claims.subject(), sorted));
    }

    @GetMapping("/effective/{userId}")
    @PreAuthorize("@perm.has(authentication, 'READ_USERS')")
    public ResponseEntity<EffectivePermissionsResponse> effective(
            @PathVariable String userId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Set<Permission> effective = adminService.getEffective(claims.tenantId(), userId);
        List<Permission> sorted = new ArrayList<>(effective);
        Collections.sort(sorted);
        return ResponseEntity.ok(new EffectivePermissionsResponse(userId, sorted));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
