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

import java.time.Instant;

public record FederationProviderResponse(
        String id,
        String tenantId,
        String providerName,
        FederationProtocol protocol,
        boolean enabled,
        String issuerUrl,
        String clientId,
        String scopes,
        String idpEntityId,
        String idpSsoUrl,
        String spEntityId,
        String emailAttribute,
        String displayNameAttribute,
        String roleAttribute,
        String defaultRole,
        boolean jitProvisioning,
        Instant createdAt,
        Instant updatedAt
) {
    public static FederationProviderResponse from(FederationProvider provider) {
        return new FederationProviderResponse(
                provider.getId(),
                provider.getTenantId(),
                provider.getProviderName(),
                provider.getProtocol(),
                provider.isEnabled(),
                provider.getIssuerUrl(),
                provider.getClientId(),
                provider.getScopes(),
                provider.getIdpEntityId(),
                provider.getIdpSsoUrl(),
                provider.getSpEntityId(),
                provider.getEmailAttribute(),
                provider.getDisplayNameAttribute(),
                provider.getRoleAttribute(),
                provider.getDefaultRole(),
                provider.isJitProvisioning(),
                provider.getCreatedAt(),
                provider.getUpdatedAt()
        );
    }
}
