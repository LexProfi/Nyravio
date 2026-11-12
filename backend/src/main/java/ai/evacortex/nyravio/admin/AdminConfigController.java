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
package ai.evacortex.nyravio.admin;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * REST API for tenant-scoped administrative configuration entries.
 *
 * <p>All mutations use deep-merge semantics: fields not mentioned in
 * the incoming payload are preserved in the stored entry. Reads return
 * the raw stored JSON parsed into a structured object.
 */
@RestController
@RequestMapping("/api/admin/config")
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class AdminConfigController {

    private static final Pattern VALID_KEY = Pattern.compile("^[a-zA-Z0-9._-]{1,255}$");

    private final AdminConfigService configService;
    private final AuditService auditService;

    public AdminConfigController(AdminConfigService configService, AuditService auditService) {
        this.configService = configService;
        this.auditService = auditService;
    }

    /**
     * Lists all configuration entries for the current tenant.
     */
    @GetMapping
    public ResponseEntity<List<AdminConfigResponse>> listAll(HttpServletRequest request) {
        requireClaims(request);
        List<AdminConfigEntry> entries = configService.readAll();
        List<AdminConfigResponse> responses = entries.stream()
                .map(e -> AdminConfigResponse.from(e, configService.parseJson(e.getConfigValue())))
                .toList();
        return ResponseEntity.ok(responses);
    }

    /**
     * Reads a single configuration entry by key for the current tenant.
     * Returns 404 if the key does not exist.
     */
    @GetMapping("/{key}")
    public ResponseEntity<AdminConfigResponse> getByKey(
            @PathVariable String key,
            HttpServletRequest request) {
        validateKey(key);
        requireClaims(request);
        return configService.readEntry(key)
                .map(e -> ResponseEntity.ok(
                        AdminConfigResponse.from(e, configService.parseJson(e.getConfigValue()))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Creates or deep-merges a configuration entry. The incoming JSON
     * value is merged on top of any existing value for the given key.
     * A new key results in a fresh entry.
     */
    @PutMapping("/{key}")
    public ResponseEntity<AdminConfigResponse> writeKey(
            @PathVariable String key,
            @Valid @RequestBody AdminConfigRequest body,
            HttpServletRequest request) {
        validateKey(key);
        TokenClaims claims = requireClaims(request);
        AdminConfigEntry entry = configService.write(
                key, body.value(), body.description(), claims.subject());

        JsonNode parsedValue = configService.parseJson(entry.getConfigValue());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.UPDATED,
                        AuditResourceType.SETTING)
                .actorId(claims.subject())
                .resourceId(key)
                .sourceAddress(request.getRemoteAddr())
                .details("{\"key\":\"" + key + "\"}")
                .build());

        return ResponseEntity.ok(AdminConfigResponse.from(entry, parsedValue));
    }

    /**
     * Deletes a configuration entry by key. Returns 204 regardless of
     * whether the key existed (idempotent delete).
     */
    @DeleteMapping("/{key}")
    public ResponseEntity<Void> deleteKey(
            @PathVariable String key,
            HttpServletRequest request) {
        validateKey(key);
        TokenClaims claims = requireClaims(request);
        configService.delete(key);

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DELETED,
                        AuditResourceType.SETTING)
                .actorId(claims.subject())
                .resourceId(key)
                .sourceAddress(request.getRemoteAddr())
                .details("{\"key\":\"" + key + "\"}")
                .build());

        return ResponseEntity.noContent().build();
    }

    private static void validateKey(String key) {
        if (key == null || !VALID_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid config key format");
        }
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException("Authentication required");
        }
        return claims;
    }
}
