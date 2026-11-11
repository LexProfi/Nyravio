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

import org.springframework.stereotype.Service;

/** Server-side shared MCP policy; every decision re-reads the live catalogue. */
@Service
public class SharedToolPolicy {

    public enum Decision { DENY, REQUIRE_APPROVAL, ALLOW }

    private final ExternalToolRegistry registry;

    public SharedToolPolicy(ExternalToolRegistry registry) {
        this.registry = registry;
    }

    public Decision decide(String tenantId, String userId,
                           String serverPrefix) {
        return registry.findAuthorizedServer(tenantId, userId, serverPrefix)
                .map(server -> switch (server.writeActionDefault()) {
                    case DENY -> Decision.DENY;
                    case REQUIRE_CONFIRMATION -> Decision.REQUIRE_APPROVAL;
                    case ALLOW -> Decision.ALLOW;
                })
                .orElse(Decision.DENY);
    }
}
