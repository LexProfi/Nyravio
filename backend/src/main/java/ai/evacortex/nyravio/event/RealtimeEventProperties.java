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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.realtime")
public record RealtimeEventProperties(
        boolean enabled,
        int heartbeatIntervalSeconds,
        int eventBufferCapacity,
        int eventBufferTtlMinutes,
        int connectionOutputBufferSize,
        int maxConnectionsPerUser,
        int maxConnectionsPerTenant,
        int maxDroppedEventsBeforeDisconnect,
        boolean crossInstanceDelivery) {

    static final boolean DEFAULT_ENABLED = true;
    static final int DEFAULT_HEARTBEAT_INTERVAL_SECONDS = 30;
    static final int DEFAULT_EVENT_BUFFER_CAPACITY = 1000;
    static final int DEFAULT_EVENT_BUFFER_TTL_MINUTES = 60;
    static final int DEFAULT_CONNECTION_OUTPUT_BUFFER_SIZE = 100;
    static final int DEFAULT_MAX_CONNECTIONS_PER_USER = 10;
    static final int DEFAULT_MAX_CONNECTIONS_PER_TENANT = 10_000;
    static final int DEFAULT_MAX_DROPPED_EVENTS_BEFORE_DISCONNECT = 500;

    public RealtimeEventProperties {
        if (heartbeatIntervalSeconds <= 0) {
            heartbeatIntervalSeconds = DEFAULT_HEARTBEAT_INTERVAL_SECONDS;
        }
        if (eventBufferCapacity <= 0) {
            eventBufferCapacity = DEFAULT_EVENT_BUFFER_CAPACITY;
        }
        if (eventBufferTtlMinutes <= 0) {
            eventBufferTtlMinutes = DEFAULT_EVENT_BUFFER_TTL_MINUTES;
        }
        if (connectionOutputBufferSize <= 0) {
            connectionOutputBufferSize = DEFAULT_CONNECTION_OUTPUT_BUFFER_SIZE;
        }
        if (maxConnectionsPerUser <= 0) {
            maxConnectionsPerUser = DEFAULT_MAX_CONNECTIONS_PER_USER;
        }
        if (maxConnectionsPerTenant <= 0) {
            maxConnectionsPerTenant = DEFAULT_MAX_CONNECTIONS_PER_TENANT;
        }
        if (maxDroppedEventsBeforeDisconnect <= 0) {
            maxDroppedEventsBeforeDisconnect = DEFAULT_MAX_DROPPED_EVENTS_BEFORE_DISCONNECT;
        }
    }
}
