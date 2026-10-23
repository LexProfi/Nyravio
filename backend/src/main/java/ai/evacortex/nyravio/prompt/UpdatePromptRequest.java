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

package ai.evacortex.nyravio.prompt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record UpdatePromptRequest(
    @NotBlank @Size(max = 120) String title,
    @Size(max = 2000) String description,
    @Size(max = 50000) String systemComponent,
    @Size(max = 50000) String userComponent,
    @Size(max = 60) String category,
    String visibility,
    String projectId,
    List<PromptVariableDefinition> variables
) {}
