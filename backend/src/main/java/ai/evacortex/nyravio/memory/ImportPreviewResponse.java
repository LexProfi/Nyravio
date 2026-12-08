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

import java.time.Instant;
import java.util.List;

/**
 * Server-owned preview of an import operation, returned before confirmation.
 * The previewToken binds to the cached payload via SHA-256 digest.
 */
public record ImportPreviewResponse(
        String previewToken,
        int totalEntries,
        int willImport,
        int willSkipDuplicate,
        int willSkipResurrection,
        int willSkipProjectDenied,
        int willSkipQuotaExceeded,
        int willSkipValidation,
        List<ImportPreviewEntry> entries,
        Instant expiresAt,
        String operationToken
) {}
