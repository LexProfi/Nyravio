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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.federation")
public record FederationProperties(
        long ssoStateTtlSeconds,
        String frontendCallbackUrl,
        long oidcDiscoveryTtlMinutes,
        long oidcJwksTtlMinutes,
        int oidcMaxCacheEntries
) {
    private static final long DEFAULT_SSO_STATE_TTL_SECONDS = 600;
    private static final String DEFAULT_FRONTEND_CALLBACK_URL = "/auth/sso/callback";

    public FederationProperties {
        if (ssoStateTtlSeconds <= 0) ssoStateTtlSeconds = DEFAULT_SSO_STATE_TTL_SECONDS;
        if (frontendCallbackUrl == null || frontendCallbackUrl.isBlank()) {
            frontendCallbackUrl = DEFAULT_FRONTEND_CALLBACK_URL;
        }
        if (oidcDiscoveryTtlMinutes <= 0) oidcDiscoveryTtlMinutes = 60;
        if (oidcJwksTtlMinutes <= 0) oidcJwksTtlMinutes = 15;
        if (oidcMaxCacheEntries <= 0) oidcMaxCacheEntries = 50;
    }
}
