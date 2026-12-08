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

/**
 * Request body for confirming a previewed import.
 *
 * @param previewToken       digest token from the preview step
 * @param allowResurrection  if true, previously forgotten facts with matching
 *                           content are re-created as new facts (new ID, no link)
 * @param operationToken     signed identity token issued at preview for
 *                           idempotent confirmation
 */
public record ImportConfirmRequest(
        @NotBlank String previewToken,
        boolean allowResurrection,
        @NotBlank String operationToken
) {}
