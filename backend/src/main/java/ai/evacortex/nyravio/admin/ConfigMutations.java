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
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@Transactional
public class ConfigMutations {
    private final AdminConfigService config;
    private final AdvisoryLockService locks;
    private final AuditService audit;

    public ConfigMutations(AdminConfigService config, AdvisoryLockService locks, AuditService audit) {
        this.config = config;
        this.locks = locks;
        this.audit = audit;
    }

    public AdminConfigResponse update(String key, AdminConfigRequest body, String actor) {
        lock(key);
        checkVersion(key, body.expectedVersion());
        AdminConfigEntry entry = config.write(key, body.value(), body.description(), actor);
        record(key, actor, AuditAction.UPDATED);
        return AdminConfigResponse.from(entry,
                config.maskSecretFields(key, config.parseJson(entry.getConfigValue())));
    }

    public Optional<AdminConfigResponse> reset(String key, String actor, String version) {
        lock(key);
        checkVersion(key, version);
        return config.getDefaultsRegistry().getDefault(key).map(defaults -> {
            if (!defaults.isObject()) throw new ConfigValidationException("Invalid configuration defaults");
            JsonNode safe = config.maskSecretFields(key, defaults);
            remove(key, actor, AuditAction.RESET);
            return AdminConfigResponse.from(new AdminConfigEntry(TenantContext.require(), key), safe);
        });
    }

    public void delete(String key, String actor, String version) {
        lock(key);
        checkVersion(key, version);
        remove(key, actor, AuditAction.DELETED);
    }

    private void checkVersion(String key, String version) {
        if (version == null || version.isBlank()) {
            throw new ConfigValidationException("Expected version is required");
        }
        if (!"absent".equals(version)
                && !version.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new ConfigValidationException("Invalid expected version");
        }
        String current = config.readEntry(key).map(AdminConfigEntry::getRevision).orElse("absent");
        if (!current.equals(version)) {
            throw new ai.evacortex.nyravio.error.ConflictException("Settings changed elsewhere. Reload before saving.");
        }
    }

    private void lock(String key) {
        locks.acquireLock("admin-config", TenantContext.require(), key);
    }

    private void remove(String key, String actor, AuditAction action) {
        if (config.readEntry(key).isEmpty()) return;
        config.delete(key);
        record(key, actor, action);
    }

    private void record(String key, String actor, AuditAction action) {
        audit.recordRequired(AuditEntry.builder(TenantContext.require(), action, AuditResourceType.SETTING)
                .actorId(actor).resourceId(key).details("{\"key\":\"" + key + "\"}").build());
    }
}
