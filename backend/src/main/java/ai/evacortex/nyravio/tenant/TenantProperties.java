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
package ai.evacortex.nyravio.tenant;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.tenant")
public record TenantProperties(
        boolean singleTenant,
        String defaultId) {

    public static final Pattern TENANT_ID_PATTERN =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$");

    public TenantProperties {
        if (defaultId == null || defaultId.isBlank()) {
            defaultId = "default";
        }
        if (!TENANT_ID_PATTERN.matcher(defaultId).matches()) {
            throw new IllegalArgumentException(
                    "nyravio.tenant.default-id must match pattern "
                            + TENANT_ID_PATTERN.pattern() + ": " + defaultId);
        }
    }
}
