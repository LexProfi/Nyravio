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

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

public class TelemetryRingBuffer {

    static final int DEFAULT_MAX_RECORDS = 200;
    static final long DEFAULT_MAX_AGE_MILLIS = 3_600_000L;
    static final String UNKNOWN_MODEL_SENTINEL = "unknown";

    private final ConcurrentLinkedDeque<AssemblyTelemetryRecord> buffer =
            new ConcurrentLinkedDeque<>();
    private final AtomicInteger size = new AtomicInteger(0);
    private final int maxRecords;
    private final long maxAgeMillis;

    public TelemetryRingBuffer(int maxRecords, long maxAgeMillis) {
        this.maxRecords = maxRecords > 0
                ? maxRecords : DEFAULT_MAX_RECORDS;
        this.maxAgeMillis = maxAgeMillis > 0
                ? maxAgeMillis : DEFAULT_MAX_AGE_MILLIS;
    }

    public void add(AssemblyTelemetryRecord record) {
        buffer.addFirst(record);
        int currentSize = size.incrementAndGet();

        if (currentSize > maxRecords) {
            if (buffer.pollLast() != null) {
                size.decrementAndGet();
            }
        }

        if (currentSize > maxRecords / 2) {
            evictStale();
        }
    }

    public List<AssemblyTelemetryRecord> recent(int limit) {
        int effectiveLimit = limit > 0 ? limit : DEFAULT_MAX_RECORDS;
        List<AssemblyTelemetryRecord> result = new ArrayList<>();
        String tenant = ai.evacortex.nyravio.tenant.TenantContext.get();
        for (AssemblyTelemetryRecord record : buffer) {
            if (!java.util.Objects.equals(tenant, record.tenantId())) continue;
            if (result.size() >= effectiveLimit) {
                break;
            }
            result.add(record);
        }
        return result;
    }

    public Map<String, List<AssemblyTelemetryRecord>>
            recentGroupedByModel(int limit) {
        List<AssemblyTelemetryRecord> flat = recent(limit);
        Map<String, List<AssemblyTelemetryRecord>> grouped =
                new LinkedHashMap<>();

        for (AssemblyTelemetryRecord record : flat) {
            String modelKey = record.normalizedModelId();
            if (modelKey == null || modelKey.isBlank()) {
                modelKey = UNKNOWN_MODEL_SENTINEL;
            }
            grouped.computeIfAbsent(modelKey, k -> new ArrayList<>())
                    .add(record);
        }
        return grouped;
    }

    int currentSize() {
        return size.get();
    }

    void clear() {
        buffer.clear();
        size.set(0);
    }

    private void evictStale() {
        long cutoff = System.currentTimeMillis() - maxAgeMillis;
        Iterator<AssemblyTelemetryRecord> it =
                buffer.descendingIterator();
        while (it.hasNext()) {
            AssemblyTelemetryRecord record = it.next();
            if (record.timestampEpochMillis() < cutoff) {
                it.remove();
                size.decrementAndGet();
            } else {
                break;
            }
        }
    }
}
