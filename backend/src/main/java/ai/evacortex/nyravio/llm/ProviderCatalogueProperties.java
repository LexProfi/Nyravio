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
package ai.evacortex.nyravio.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.provider-catalogue")
public record ProviderCatalogueProperties(
        long cacheTtlSeconds,
        int maxCachedTenants
) {
    public ProviderCatalogueProperties {
        if (cacheTtlSeconds <= 0) cacheTtlSeconds = 300;
        if (maxCachedTenants <= 0) maxCachedTenants = 1000;
    }
}
