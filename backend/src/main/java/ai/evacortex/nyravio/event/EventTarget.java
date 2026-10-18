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
package ai.evacortex.nyravio.event;

public record EventTarget(EventScope scope, String targetId) {

    public static EventTarget broadcast() {
        return new EventTarget(EventScope.TENANT_BROADCAST, null);
    }

    public static EventTarget forUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank for USER_TARGETED scope");
        }
        return new EventTarget(EventScope.USER_TARGETED, userId);
    }

    public static EventTarget forProject(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId must not be blank for PROJECT_TARGETED scope");
        }
        return new EventTarget(EventScope.PROJECT_TARGETED, projectId);
    }
}
