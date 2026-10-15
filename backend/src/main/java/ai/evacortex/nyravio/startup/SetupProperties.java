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

@ConfigurationProperties(prefix = "nyravio.setup")
public record SetupProperties(List<String> networkAllowlist) {

    private static final List<String> DEFAULT_ALLOWLIST = List.of(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    public SetupProperties {
        if (networkAllowlist == null || networkAllowlist.isEmpty()) {
            networkAllowlist = DEFAULT_ALLOWLIST;
        }
    }
}
