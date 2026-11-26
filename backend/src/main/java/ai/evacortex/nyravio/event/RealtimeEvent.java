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
 * @param sequenceId per-tenant monotonic sequence number allocated by
 *                   {@link EventLogSequenceService} (used for ordering and replay)
 * @param sseId      string SSE event ID, currently the numeric sequence as a
 *                   string — used as the Last-Event-ID cursor for reconnection
 */
public record RealtimeEvent(
        long sequenceId,
        String sseId,
        String type,
        Instant timestamp,
        Map<String, Object> payload,
        EventTarget target) {
}
