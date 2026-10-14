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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record FederationProviderRequest(
        @NotBlank String providerName,
        @NotNull FederationProtocol protocol,
        Boolean enabled,
        String issuerUrl,
        String clientId,
        String clientSecretRef,
        String scopes,
        String idpEntityId,
        String idpSsoUrl,
        String spEntityId,
        String idpCertificates,
        String emailAttribute,
        String displayNameAttribute,
        String roleAttribute,
        String defaultRole,
        Boolean jitProvisioning
) {}
