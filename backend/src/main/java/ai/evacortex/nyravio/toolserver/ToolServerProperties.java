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
package ai.evacortex.nyravio.toolserver;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "nyravio.tool-server")
public record ToolServerProperties(
        int maxServersPerTenant,
        long initTimeoutSeconds,
        long callTimeoutSeconds,
        long discoveryTimeoutSeconds,
        long connectTimeoutSeconds,
        boolean allowPrivateNetworks
) {
    // Legacy constructor for existing direct-in-process integrations and tests.
    public ToolServerProperties(int maxServersPerTenant, long initTimeoutSeconds,
                                long callTimeoutSeconds, long discoveryTimeoutSeconds,
                                long connectTimeoutSeconds) {
        this(maxServersPerTenant, initTimeoutSeconds, callTimeoutSeconds,
                discoveryTimeoutSeconds, connectTimeoutSeconds, true);
    }


    static final int DEFAULT_MAX_SERVERS = 50;
    static final long DEFAULT_INIT_TIMEOUT = 15;
    static final long DEFAULT_CALL_TIMEOUT = 30;
    static final long DEFAULT_DISCOVERY_TIMEOUT = 10;
    static final long DEFAULT_CONNECT_TIMEOUT = 5;

    @ConstructorBinding
    public ToolServerProperties {
        if (maxServersPerTenant <= 0) {
            maxServersPerTenant = DEFAULT_MAX_SERVERS;
        }
        if (initTimeoutSeconds <= 0) {
            initTimeoutSeconds = DEFAULT_INIT_TIMEOUT;
        }
        if (callTimeoutSeconds <= 0) {
            callTimeoutSeconds = DEFAULT_CALL_TIMEOUT;
        }
        if (discoveryTimeoutSeconds <= 0) {
            discoveryTimeoutSeconds = DEFAULT_DISCOVERY_TIMEOUT;
        }
        if (connectTimeoutSeconds <= 0) {
            connectTimeoutSeconds = DEFAULT_CONNECT_TIMEOUT;
        }
    }
}
