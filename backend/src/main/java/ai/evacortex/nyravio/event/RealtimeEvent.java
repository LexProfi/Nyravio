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

import java.time.Instant;
import java.util.Map;

/**
 * An event in the realtime SSE stream.
 *
 * @param sequenceId per-buffer monotonic sequence number (used for ordering and replay)
 * @param sseId      composite SSE event ID in format {@code "incarnation:sequence"} that
 *                   survives JVM restarts and buffer eviction without collisions
 */
public record RealtimeEvent(
        long sequenceId,
        String sseId,
        String type,
        Instant timestamp,
        Map<String, Object> payload,
        EventTarget target) {
}
