/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tenant;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.tenant")
public record TenantProperties(
        boolean singleTenant,
        String defaultId) {

    public TenantProperties {
        if (defaultId == null || defaultId.isBlank()) {
            defaultId = "default";
        }
    }
}
