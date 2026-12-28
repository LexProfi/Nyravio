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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class TelemetryRingBufferTest {

    private static final int MAX_RECORDS = 5;
    private static final long MAX_AGE_MILLIS = 60_000L;

    @Test
    void scopesBeforeLimitingAndGrouping() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        try {
            ai.evacortex.nyravio.tenant.TenantContext.set("alpha");
            var first = record("same");
            buffer.add(first);
            ai.evacortex.nyravio.tenant.TenantContext.set("beta");
            buffer.add(record("second"));
            ai.evacortex.nyravio.tenant.TenantContext.set("alpha");
            assertThat(buffer.recent(1)).containsExactly(first);
            assertThat(buffer.recentGroupedByModel(2)).containsOnlyKeys("same");
        } finally {
            ai.evacortex.nyravio.tenant.TenantContext.clear();
        }
    }

    private AssemblyTelemetryRecord record(String model, long ts) {
        return new AssemblyTelemetryRecord(
                "corr-1", "conv-1", model,
                1000, 200, 800, 0.5,
                PressureMode.NORMAL, 10, ts,
                List.of());
    }

    private AssemblyTelemetryRecord record(String model) {
        return record(model, System.currentTimeMillis());
    }

    @Test
    void addAndRetrieveSingleRecord() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        var rec = record("gpt-4");
        buffer.add(rec);

        List<AssemblyTelemetryRecord> result = buffer.recent(10);
        assertThat(result).containsExactly(rec);
        assertThat(buffer.currentSize()).isEqualTo(1);
    }

    @Test
    void newestFirstOrdering() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        long now = System.currentTimeMillis();
        var rec1 = record("m1", now - 2000);
        var rec2 = record("m2", now - 1000);
        var rec3 = record("m3", now);
        buffer.add(rec1);
        buffer.add(rec2);
        buffer.add(rec3);

        List<AssemblyTelemetryRecord> result = buffer.recent(10);
        assertThat(result).containsExactly(rec3, rec2, rec1);
    }

    @Test
    void countBasedEviction() {
        var buffer = new TelemetryRingBuffer(3, MAX_AGE_MILLIS);
        long now = System.currentTimeMillis();
        buffer.add(record("m1", now - 3000));
        buffer.add(record("m2", now - 2000));
        buffer.add(record("m3", now - 1000));
        buffer.add(record("m4", now));

        assertThat(buffer.currentSize()).isLessThanOrEqualTo(3);
        List<AssemblyTelemetryRecord> result = buffer.recent(10);
        assertThat(result).hasSize(3);
        assertThat(result.getFirst().normalizedModelId()).isEqualTo("m4");
    }

    @Test
    void recentRespectsLimit() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        for (int i = 0; i < 5; i++) {
            buffer.add(record("m" + i));
        }

        List<AssemblyTelemetryRecord> result = buffer.recent(2);
        assertThat(result).hasSize(2);
    }

    @Test
    void emptyBufferReturnsEmptyList() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        assertThat(buffer.recent(10)).isEmpty();
        assertThat(buffer.recentGroupedByModel(10)).isEmpty();
        assertThat(buffer.currentSize()).isZero();
    }

    @Test
    void groupedByModelPartitions() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        buffer.add(record("gpt-4"));
        buffer.add(record("claude-3"));
        buffer.add(record("gpt-4"));

        Map<String, List<AssemblyTelemetryRecord>> grouped =
                buffer.recentGroupedByModel(10);
        assertThat(grouped).containsKeys("gpt-4", "claude-3");
        assertThat(grouped.get("gpt-4")).hasSize(2);
        assertThat(grouped.get("claude-3")).hasSize(1);
    }

    @Test
    void nullModelGroupedUnderSentinel() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        buffer.add(record(null));
        buffer.add(record(""));
        buffer.add(record("gpt-4"));

        Map<String, List<AssemblyTelemetryRecord>> grouped =
                buffer.recentGroupedByModel(10);
        assertThat(grouped.get(
                TelemetryRingBuffer.UNKNOWN_MODEL_SENTINEL))
                .hasSize(2);
        assertThat(grouped.get("gpt-4")).hasSize(1);
    }

    @Test
    void ageBasedEvictionRemovesOldRecords() {
        var buffer = new TelemetryRingBuffer(10, 1000);
        long now = System.currentTimeMillis();
        buffer.add(record("old", now - 2000));
        buffer.add(record("old", now - 1500));

        for (int i = 0; i < 6; i++) {
            buffer.add(record("new", now));
        }

        List<AssemblyTelemetryRecord> result = buffer.recent(20);
        for (AssemblyTelemetryRecord rec : result) {
            assertThat(rec.normalizedModelId()).isEqualTo("new");
        }
    }

    @Test
    void concurrentAddDoesNotCrash() throws InterruptedException {
        var buffer = new TelemetryRingBuffer(50, MAX_AGE_MILLIS);
        int threadCount = 8;
        int recordsPerThread = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int t = 0; t < threadCount; t++) {
            int threadId = t;
            executor.submit(() -> {
                try {
                    for (int i = 0; i < recordsPerThread; i++) {
                        buffer.add(record("model-" + threadId));
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();

        assertThat(buffer.currentSize()).isLessThanOrEqualTo(50);
        assertThat(buffer.recent(100)).isNotEmpty();
    }

    @Test
    void groupedByModelRespectsLimit() {
        var buffer = new TelemetryRingBuffer(MAX_RECORDS, MAX_AGE_MILLIS);
        buffer.add(record("gpt-4"));
        buffer.add(record("claude-3"));
        buffer.add(record("gpt-4"));
        buffer.add(record("claude-3"));

        Map<String, List<AssemblyTelemetryRecord>> grouped =
                buffer.recentGroupedByModel(2);
        int total = grouped.values().stream()
                .mapToInt(List::size).sum();
        assertThat(total).isEqualTo(2);
    }

    @Test
    void defaultConstants() {
        assertThat(TelemetryRingBuffer.DEFAULT_MAX_RECORDS)
                .isEqualTo(200);
        assertThat(TelemetryRingBuffer.DEFAULT_MAX_AGE_MILLIS)
                .isEqualTo(3_600_000L);
    }
}
