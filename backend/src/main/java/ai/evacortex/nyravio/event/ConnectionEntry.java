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
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

public class ConnectionEntry {

    private final String connectionId;
    private final String tenantId;
    private final String userId;
    private final Sinks.Many<ServerSentEvent<String>> sink;
    private final Instant connectedAt;
    private final AtomicInteger droppedEventCount = new AtomicInteger(0);

    public ConnectionEntry(String connectionId, String tenantId, String userId,
                           Sinks.Many<ServerSentEvent<String>> sink) {
        this.connectionId = connectionId;
        this.tenantId = tenantId;
        this.userId = userId;
        this.sink = sink;
        this.connectedAt = Instant.now();
    }

    public String connectionId() {
        return connectionId;
    }

    public String tenantId() {
        return tenantId;
    }

    public String userId() {
        return userId;
    }

    public Sinks.Many<ServerSentEvent<String>> sink() {
        return sink;
    }

    public Instant connectedAt() {
        return connectedAt;
    }

    public int getAndResetDroppedCount() {
        return droppedEventCount.getAndSet(0);
    }

    public int incrementDropped() {
        return droppedEventCount.incrementAndGet();
    }

    public int droppedCount() {
        return droppedEventCount.get();
    }
}
