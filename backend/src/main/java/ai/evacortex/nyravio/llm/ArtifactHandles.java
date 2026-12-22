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
package ai.evacortex.nyravio.llm;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** One stream, with a snapshot of the authorized thread's handles before provider subscription. */
final class ArtifactHandles {
    private static final Pattern VALID = Pattern.compile("[a-zA-Z0-9_.:-]{1,255}");
    private final Map<String, String> existing;
    private final Map<String, String> identifiers = new HashMap<>();
    private String current;

    ArtifactHandles(Map<String, String> existing) {
        this.existing = existing;
    }

    String identifier(String handle) {
        return identifiers.get(handle);
    }

    StreamEvent resolve(StreamEvent event) {
        if (!(event instanceof StreamEvent.ArtifactEvent art)) return event;
        if (current == null || (art.content() == null && art.versionId() == null)) {
            String logical = art.artifactId();
            // A repeated opening in one response is a separate block, never a delta.
            if (logical == null || !VALID.matcher(logical).matches() || identifiers.containsValue(logical)) {
                logical = UUID.randomUUID().toString();
            }
            current = existing.get(logical);
            if (current == null) current = UUID.randomUUID().toString();
            identifiers.put(current, logical);
        }
        return new StreamEvent.ArtifactEvent(current, art.type(), art.title(), art.language(),
                art.content(), art.versionId());
    }
}
