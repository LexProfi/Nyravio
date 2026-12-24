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
package ai.evacortex.nyravio.memory;

import java.util.Objects;

/** Immutable, text-free authorization scope of a single execution's search hit. */
public record MemoryReference(String tenant, String user, String chat, String project,
                              String id, int version, String factProject) {
    public boolean inScope(String tenantId, String userId, String chatId, String projectId) {
        return tenant.equals(tenantId) && user.equals(userId) && chat.equals(chatId)
                && Objects.equals(project, projectId)
                && (factProject == null || factProject.equals(projectId));
    }

    public boolean matches(UserFact fact) {
        return !fact.isForgotten() && id.equals(fact.getId()) && version == fact.getVersion()
                && tenant.equals(fact.getTenantId()) && user.equals(fact.getUserId())
                && Objects.equals(factProject, fact.getProjectId());
    }
}
