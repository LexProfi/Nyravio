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

/**
 * Import entry that accepts both v1 (with server-internal fields) and v2
 * (without them) formats. Server-internal fields from v1 payloads are
 * accepted for deserialization but ignored during import processing.
 */
public record MemoryImportEntry(
        String id,                    // v1 only, ignored on import
        String content,
        String category,
        String source,
        String projectId,
        String conversationId,        // v1 only, ignored on import
        Long version,                 // v1 only, ignored on import
        Integer contentVersion,       // v1 only, ignored on import
        String originAuthor,          // claimed, not authoritative — stored in metadata
        String extractionMethod,
        String lastModifiedBy,        // ignored on import
        Integer accessCount,          // ignored on import
        String sourceMessageId,       // v1 only, ignored on import
        String sourceConversationId,  // v1 only, ignored on import
        Instant createdAt,
        Instant lastAccessedAt
) {}
