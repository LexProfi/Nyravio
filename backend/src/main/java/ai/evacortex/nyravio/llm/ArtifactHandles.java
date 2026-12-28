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

import ai.evacortex.nyravio.artifact.ArtifactService.RevisionConflict;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** One stream, with a snapshot of the authorized thread's handles before provider subscription. */
final class ArtifactHandles {
    private static final Pattern VALID = Pattern.compile("[a-zA-Z0-9_.:-]{1,255}");
    private final Map<String, String> existing;
    private final Map<String, String> identifiers = new HashMap<>();
    private final Set<String> used = new HashSet<>();
    private List<MessageEntry.CanvasRange> dispatched = List.of();
    private final Map<String, Integer> initialVersions = new HashMap<>();
    private String current;

    void capture(List<MessageEntry> messages) {
        dispatched = messages == null ? List.of() : messages.stream()
                .flatMap(m -> m.canvas().stream()).toList();
        for (var range : dispatched) initialVersions.putIfAbsent(range.identifier(), range.version());
    }

    int baseVersion(String handle) {
        var ranges = dispatched.stream().filter(r -> r.identifier().equals(identifier(handle)))
                .sorted(Comparator.comparingInt(MessageEntry.CanvasRange::start)).toList();
        if (ranges.isEmpty()) return 0;
        var first = ranges.getFirst();
        if (initialVersions.get(first.identifier()) != first.version()) {
            throw new RevisionConflict();
        }
        int end = 0;
        for (var range : ranges) {
            if (range.historical() || range.version() != first.version() || range.length() != first.length()
                    || range.start() > end) throw new RevisionConflict();
            end = Math.max(end, range.end());
        }
        if (end != first.length()) throw new RevisionConflict();
        return first.version();
    }

    ArtifactHandles(Map<String, String> existing) {
        this.existing = existing;
    }

    String identifier(String handle) {
        return identifiers.get(handle);
    }

    StreamEvent resolve(StreamEvent event) {
        if (event instanceof StreamEvent.ValidatedAuxEvent validated) capture(validated.messages());
        if (!(event instanceof StreamEvent.ArtifactEvent art)) return event;
        if (current == null || (art.content() == null && art.versionId() == null)) {
            String logical = art.artifactId();
            // A repeated opening in one response is a separate block, never a delta.
            if (logical == null || !VALID.matcher(logical).matches() || used.contains(logical)) {
                logical = UUID.randomUUID().toString();
            }
            used.add(logical);
            current = existing.get(logical);
            if (current == null) current = UUID.randomUUID().toString();
            identifiers.put(current, logical);
        }
        String type = switch (art.type()) {
            case "text" -> "code";
            case "text/html" -> "document";
            case null, default -> art.type();
        };
        return new StreamEvent.ArtifactEvent(current, type, art.title(), art.language(),
                art.content(), art.versionId());
    }
}
