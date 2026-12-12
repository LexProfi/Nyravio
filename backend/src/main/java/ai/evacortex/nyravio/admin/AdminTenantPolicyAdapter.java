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

import ai.evacortex.nyravio.identity.TenantPolicyProvider;
import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
public class AdminTenantPolicyAdapter implements TenantPolicyProvider {

    private static final String SSO_ONLY_KEY = "identity.federation.sso-only";
    private static final String MFA_REQUIRED_KEY = "identity.mfa.required";
    private static final String SETUP_COMPLETED_KEY = "setup.completed";

    private final AdminConfigRepository repo;

    public AdminTenantPolicyAdapter(AdminConfigRepository repo) {
        this.repo = repo;
    }

    @Override
    public boolean isSsoOnly(String tenantId) {
        return repo.findByTenantIdAndConfigKey(tenantId, SSO_ONLY_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(false);
    }

    @Override
    public boolean isMfaRequired(String tenantId) {
        return repo.findByTenantIdAndConfigKey(tenantId, MFA_REQUIRED_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(false);
    }

    @Override
    public boolean isSetupCompleted(String tenantId) {
        return repo.findByTenantIdAndConfigKey(tenantId, SETUP_COMPLETED_KEY)
                .isPresent();
    }

    @Override
    public void markSetupCompleted(String tenantId, Instant completedAt) {
        AdminConfigEntry entry = new AdminConfigEntry(tenantId, SETUP_COMPLETED_KEY);
        entry.setConfigValue("{\"completedAt\":\"" + completedAt + "\"}");
        entry.setUpdatedBy("setup-wizard");
        entry.setUpdatedAt(completedAt);
        repo.save(entry);
    }
}
