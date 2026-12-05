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
 * Structured import summary per spec §3.14.
 * Per-reason skip counts: duplicate, project unavailable, quota exceeded,
 * validation error, resurrection blocked.
 */
public record MemoryImportResponse(
        int totalInFile,
        int imported,
        int skipped,
        int skippedDuplicate,
        int skippedResurrection,
        int skippedProjectDenied,
        int skippedQuotaExceeded,
        int skippedValidation,
        int formatVersion,
        String message
) {}
