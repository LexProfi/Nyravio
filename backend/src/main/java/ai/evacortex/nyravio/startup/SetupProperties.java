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
package ai.evacortex.nyravio.startup;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the initial setup wizard.
 *
 * <p>Access is controlled by EITHER a network allowlist (default: loopback)
 * OR a one-time setup token. The setup token is recommended for Docker and
 * reverse-proxy deployments where the real client IP may not be available.
 *
 * <p>When running behind a reverse proxy, configure
 * {@code server.forward-headers-strategy=native} so that
 * {@code request.getRemoteAddr()} returns the forwarded client IP.
 *
 * @param networkAllowlist CIDR or exact IP addresses allowed to access the
 *                         setup wizard. Defaults to loopback addresses.
 * @param token            optional one-time setup token. When set, the
 *                         client must present this token in the
 *                         {@code X-Setup-Token} header. This bypasses the
 *                         network allowlist check and is recommended for
 *                         Docker deployments. Configure via environment
 *                         variable {@code NYRAVIO_SETUP_TOKEN}.
 */
@ConfigurationProperties(prefix = "nyravio.setup")
public record SetupProperties(List<String> networkAllowlist, String token) {

    private static final List<String> DEFAULT_ALLOWLIST = List.of(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    public SetupProperties {
        if (networkAllowlist == null || networkAllowlist.isEmpty()) {
            networkAllowlist = DEFAULT_ALLOWLIST;
        }
    }
}
