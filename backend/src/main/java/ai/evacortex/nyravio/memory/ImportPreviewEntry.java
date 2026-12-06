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

/**
 * Per-entry evaluation result for import preview.
 *
 * @param content           the fact content
 * @param category          normalized category
 * @param projectId         target project or null for global
 * @param predictedOutcome  WILL_IMPORT, DUPLICATE, RESURRECTION_WARNING,
 *                          PROJECT_DENIED, QUOTA_EXCEEDED, VALIDATION_FAILED
 */
public record ImportPreviewEntry(
        String content,
        String category,
        String projectId,
        String predictedOutcome
) {}
