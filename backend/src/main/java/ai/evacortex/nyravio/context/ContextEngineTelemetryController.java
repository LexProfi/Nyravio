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
package ai.evacortex.nyravio.context;

import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/context-engine/telemetry")
public class ContextEngineTelemetryController {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 500;

    private final TelemetryRingBuffer telemetryBuffer;
    private final ContextEngineProperties properties;

    public ContextEngineTelemetryController(
            TelemetryRingBuffer telemetryBuffer,
            ContextEngineProperties properties) {
        this.telemetryBuffer = telemetryBuffer;
        this.properties = properties;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<?> getTelemetry(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(name = "group-by-model",
                    defaultValue = "false") boolean groupByModel) {

        int effectiveLimit = Math.max(1,
                Math.min(limit, MAX_LIMIT));

        if (groupByModel) {
            Map<String, List<AssemblyTelemetryRecord>> grouped =
                    telemetryBuffer.recentGroupedByModel(
                            effectiveLimit);
            return ResponseEntity.ok(Map.of(
                    "enabled", properties.enabled(),
                    "groupedByModel", grouped));
        }

        List<AssemblyTelemetryRecord> records =
                telemetryBuffer.recent(effectiveLimit);
        return ResponseEntity.ok(Map.of(
                "enabled", properties.enabled(),
                "records", records));
    }
}
