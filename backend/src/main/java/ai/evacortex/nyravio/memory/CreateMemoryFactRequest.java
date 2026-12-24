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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateMemoryFactRequest(
        @NotBlank @Size(max = 2000) String content,
        String category,
        String projectId,
        @Size(max = 96) String singleValueKey,
        boolean persistentPreference
) {
    public CreateMemoryFactRequest(String content, String category, String projectId) {
        this(content, category, projectId, null, false);
    }
}
