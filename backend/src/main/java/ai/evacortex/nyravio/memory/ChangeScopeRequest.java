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

import jakarta.validation.constraints.NotNull;

/**
 * Request body for changing a fact's scope (global ↔ project).
 *
 * @param projectId target project ID, or null/blank for global scope
 * @param expectedVersion optimistic lock version from the client's last read
 */
public record ChangeScopeRequest(
        String projectId,
        @NotNull Long expectedVersion,
        String operationToken
) {}
