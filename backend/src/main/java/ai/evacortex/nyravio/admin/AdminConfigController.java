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
import java.util.Optional;
import java.util.regex.Pattern;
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
import org.springframework.web.bind.annotation.RequestParam;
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

    @GetMapping("/personal-tool-servers/defaults")
    public java.util.Map<String, Object> personalToolDefaults() {
        return personalTools.defaults();
    }

    @GetMapping("/prompts/builtins")
    public java.util.Map<String, Object> promptDefaults() throws java.io.IOException {
        return java.util.Map.of(
                "preferences", ai.evacortex.nyravio.preferences.UserPreferencesService.templateDefaults(),
                "memory", ai.evacortex.nyravio.memory.MemoryModuleConfigResolver.defaults(),
                "core", ai.evacortex.nyravio.context.SystemPromptProvider.PLATFORM_BASE_PROMPT,
                "behavior", new org.springframework.core.io.ClassPathResource("skills/platform.txt").getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                "background", ai.evacortex.nyravio.task.BackgroundTaskConfig.defaults(),
                "profiles", java.util.Arrays.stream(ai.evacortex.nyravio.model.PromptProfile.values())
                        .map(ai.evacortex.nyravio.model.PromptProfile::preview).toList());
    }

    private static final Pattern VALID_KEY = Pattern.compile("^[a-zA-Z0-9._-]{1,255}$");

    private final AdminConfigService configService;
    private final AuditService auditService;
    private final ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService personalTools;

    public AdminConfigController(AdminConfigService configService,
                                 AuditService auditService,
                                 ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService personalTools) {
        this.personalTools = personalTools;
        this.configService = configService;
        this.auditService = auditService;
    }

    /**
     * Lists all configuration entries for the current tenant.
     * When {@code defaults=true}, values are merged with registered defaults.
     */
    @GetMapping
    public ResponseEntity<List<AdminConfigResponse>> listAll(
            @RequestParam(defaultValue = "false") boolean defaults,
            HttpServletRequest request) {
        requireClaims(request);
        List<AdminConfigEntry> entries = configService.readAll();
        List<AdminConfigResponse> responses = entries.stream()
                .filter(entry -> !managedProviderKey(entry.getConfigKey()))
                .map(e -> {
                    JsonNode value = defaults
                            ? configService.readWithDefaults(e.getConfigKey())
                                    .orElseGet(() -> configService.parseJson(e.getConfigValue()))
                            : configService.parseJson(e.getConfigValue());
                    JsonNode masked = configService.maskSecretFields(
                            e.getConfigKey(), value);
                    return AdminConfigResponse.from(e, masked);
                })
                .toList();
        return ResponseEntity.ok(responses);
    }

    /**
     * Reads a single configuration entry by key for the current tenant.
     * When {@code defaults=true}, the stored value is merged with registered
     * defaults so the caller sees the effective configuration.
     * Returns 404 if the key does not exist and no defaults are registered.
     */
    @GetMapping("/{key}")
    public ResponseEntity<AdminConfigResponse> getByKey(
            @PathVariable String key,
            @RequestParam(defaultValue = "false") boolean defaults,
            HttpServletRequest request) {
        validateKey(key);
        TokenClaims claims = requireClaims(request);

        if (defaults) {
            Optional<AdminConfigEntry> entry = configService.readEntry(key);
            Optional<JsonNode> merged = configService.readWithDefaults(key);
            if (merged.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            AdminConfigEntry base = entry.orElseGet(() ->
                    new AdminConfigEntry(claims.tenantId(), key));
            JsonNode masked = configService.maskSecretFields(key, merged.get());
            return ResponseEntity.ok(AdminConfigResponse.from(base, masked));
        }

        return configService.readEntry(key)
                .map(e -> {
                    JsonNode value = configService.parseJson(e.getConfigValue());
                    JsonNode masked = configService.maskSecretFields(key, value);
                    return ResponseEntity.ok(
                            AdminConfigResponse.from(e, masked));
                })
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

        JsonNode parsedValue = configService.maskSecretFields(
                key, configService.parseJson(entry.getConfigValue()));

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
     * Resets a configuration entry to its registered defaults by deleting
     * the stored override. Returns the default values if registered,
     * or 404 if no defaults exist for this key.
     */
    @PostMapping("/{key}/reset")
    public ResponseEntity<AdminConfigResponse> resetKey(
            @PathVariable String key,
            HttpServletRequest request) {
        validateKey(key);
        TokenClaims claims = requireClaims(request);
        configService.delete(key);

        Optional<JsonNode> defaults = configService.getDefaultsRegistry().getDefault(key);
        if (defaults.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DELETED,
                        AuditResourceType.SETTING)
                .actorId(claims.subject())
                .resourceId(key)
                .sourceAddress(request.getRemoteAddr())
                .details("{\"key\":\"" + key + "\",\"action\":\"reset_to_defaults\"}")
                .build());

        AdminConfigEntry placeholder = new AdminConfigEntry(claims.tenantId(), key);
        return ResponseEntity.ok(AdminConfigResponse.from(placeholder, defaults.get()));
    }

    /**
     * Returns the audit history for a specific configuration key.
     * Each entry represents a write, reset or delete operation recorded
     * by the audit subsystem.
     */
    @GetMapping("/{key}/history")
    public ResponseEntity<List<ConfigHistoryEntry>> getHistory(
            @PathVariable String key,
            HttpServletRequest request) {
        validateKey(key);
        TokenClaims claims = requireClaims(request);

        List<AuditEntry> entries = auditService.recentHistory(
                claims.tenantId(), AuditResourceType.SETTING, key);

        List<ConfigHistoryEntry> history = entries.stream()
                .map(e -> new ConfigHistoryEntry(
                        e.getAction().name(),
                        e.getActorId(),
                        e.getCreatedAt(),
                        e.getDetails()))
                .toList();

        return ResponseEntity.ok(history);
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

    private static boolean managedProviderKey(String key) {
        return "llm.provider.catalogue".equals(key) || "llm.provider.high-water".equals(key);
    }

    private static void validateKey(String key) {
        if (managedProviderKey(key)) {
            throw new IllegalArgumentException("Use the provider management endpoint");
        }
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
