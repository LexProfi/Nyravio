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
package ai.evacortex.nyravio.observability;

import java.util.Locale;

public enum EndpointGroup {

    AUTH,
    ADMIN,
    CHAT,
    RETRIEVAL,
    HEALTH,
    OTHER;

    public static EndpointGroup classify(String path) {
        if (path == null || path.isEmpty()) {
            return OTHER;
        }
        String normalized = path.toLowerCase(Locale.ROOT);

        if (normalized.startsWith("/api/auth/") || normalized.equals("/api/auth")
                || normalized.startsWith("/api/setup")) {
            return AUTH;
        }
        if (normalized.startsWith("/api/admin/") || normalized.equals("/api/admin")
                || normalized.startsWith("/api/groups/") || normalized.equals("/api/groups")
                || normalized.startsWith("/api/permissions/") || normalized.equals("/api/permissions")) {
            return ADMIN;
        }
        if (normalized.startsWith("/api/chat/") || normalized.equals("/api/chat")
                || normalized.startsWith("/api/conversations/") || normalized.equals("/api/conversations")) {
            return CHAT;
        }
        if (normalized.startsWith("/api/retrieval/") || normalized.equals("/api/retrieval")
                || normalized.startsWith("/api/search/") || normalized.equals("/api/search")) {
            return RETRIEVAL;
        }
        if (normalized.startsWith("/actuator/") || normalized.startsWith("/health/")) {
            return HEALTH;
        }
        return OTHER;
    }
}
