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
package ai.evacortex.nyravio.net;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.transport")
public record TransportProperties(
        int maxConnectionsTotal,
        int maxConnectionsPerRoute,
        int defaultConnectTimeoutSeconds,
        int defaultSocketTimeoutSeconds
) {
    public TransportProperties {
        if (maxConnectionsTotal <= 0) maxConnectionsTotal = 64;
        if (maxConnectionsPerRoute <= 0) maxConnectionsPerRoute = 16;
        if (defaultConnectTimeoutSeconds <= 0) defaultConnectTimeoutSeconds = 10;
        if (defaultSocketTimeoutSeconds <= 0) defaultSocketTimeoutSeconds = 120;
    }
}
