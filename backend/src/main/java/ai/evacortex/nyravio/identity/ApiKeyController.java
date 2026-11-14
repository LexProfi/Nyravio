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
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/api-key")
public class ApiKeyController {

    private final ApiKeyService apiKeyService;
    private final ReauthService reauthService;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public ApiKeyController(ApiKeyService apiKeyService, ReauthService reauthService,
                            UserRepository userRepository, AuditService auditService) {
        this.apiKeyService = apiKeyService;
        this.reauthService = reauthService;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getApiKeyStatus(HttpServletRequest httpRequest) {
        TokenClaims claims = requireClaims(httpRequest);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean hasKey = user.getApiKeyHash() != null;
        Instant expiresAt = user.getApiKeyExpiresAt();
        boolean expired = hasKey && expiresAt != null && expiresAt.isBefore(Instant.now());
        return ResponseEntity.ok(Map.of(
                "hasKey", hasKey,
                "expiresAt", expiresAt != null ? expiresAt.toString() : "",
                "expired", expired));
    }

    @PostMapping
    @Transactional
    public ResponseEntity<ApiKeyResponse> generateApiKey(
            @Valid @RequestBody ApiKeyGenerateRequest request,
            HttpServletRequest httpRequest) {

        TokenClaims claims = requireClaims(httpRequest);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        reauthService.verifyReauth(user, claims.tenantId(),
                request.totpCode(), request.recoveryCode(), httpRequest.getRemoteAddr());

        String rawKey = apiKeyService.generateApiKey(user, request.expiresAt());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.API_KEY_GENERATED,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(httpRequest.getRemoteAddr())
                .build());

        return ResponseEntity.ok(new ApiKeyResponse(rawKey, request.expiresAt()));
    }

    @DeleteMapping
    @Transactional
    public ResponseEntity<Void> revokeApiKey(HttpServletRequest httpRequest) {
        TokenClaims claims = requireClaims(httpRequest);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        apiKeyService.revokeApiKey(user);

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.API_KEY_REVOKED,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(httpRequest.getRemoteAddr())
                .build());

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
