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

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import org.springframework.stereotype.Service;

@Service
public class MfaPolicyService {

    private static final String MFA_REQUIRED_KEY = "identity.mfa.required";

    private final AdminConfigRepository adminConfigRepository;

    public MfaPolicyService(AdminConfigRepository adminConfigRepository) {
        this.adminConfigRepository = adminConfigRepository;
    }

    public boolean isMfaRequired(String tenantId) {
        return adminConfigRepository.findByTenantIdAndConfigKey(tenantId, MFA_REQUIRED_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(false);
    }
}
