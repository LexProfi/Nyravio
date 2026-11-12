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

    /**
     * Approval subject is tied to this exact tenant, configured server and
     * policy revision, not a mutable display-name alias.
     */
    public java.util.Optional<String> fingerprint(String tenantId, String userId,
                                                   String serverPrefix) {
        return registry.findAuthorizedServer(tenantId, userId, serverPrefix)
                .map(server -> {
                    try {
                        var sha = java.security.MessageDigest.getInstance("SHA-256");
                        String subject = tenantId + "\u0000" + server.id()
                                + "\u0000" + server.endpoint()
                                + "\u0000" + server.protocol()
                                + "\u0000" + server.writeActionDefault()
                                + "\u0000" + server.accessGroups()
                                + "\u0000" + server.updatedAt();
                        return java.util.HexFormat.of().formatHex(
                                sha.digest(subject.getBytes(
                                        java.nio.charset.StandardCharsets.UTF_8)));
                    } catch (java.security.NoSuchAlgorithmException e) {
                        throw new IllegalStateException("SHA-256 unavailable", e);
                    }
                });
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
