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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class RealtimeEventPropertiesTest {

    @Nested
    class Defaults {

        @Test
        void appliesDefaultsForZeroValues() {
            RealtimeEventProperties props = new RealtimeEventProperties(false, 0, 0, 0, 0, 0, 0, 0, false);
            assertThat(props.heartbeatIntervalSeconds())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_HEARTBEAT_INTERVAL_SECONDS);
            assertThat(props.eventBufferCapacity())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_EVENT_BUFFER_CAPACITY);
            assertThat(props.eventBufferTtlMinutes())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_EVENT_BUFFER_TTL_MINUTES);
            assertThat(props.connectionOutputBufferSize())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_CONNECTION_OUTPUT_BUFFER_SIZE);
            assertThat(props.maxConnectionsPerUser())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_MAX_CONNECTIONS_PER_USER);
            assertThat(props.maxConnectionsPerTenant())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_MAX_CONNECTIONS_PER_TENANT);
            assertThat(props.maxDroppedEventsBeforeDisconnect())
                    .isEqualTo(RealtimeEventProperties.DEFAULT_MAX_DROPPED_EVENTS_BEFORE_DISCONNECT);
        }

        @Test
        void appliesDefaultsForNegativeValues() {
            RealtimeEventProperties props = new RealtimeEventProperties(true, -1, -5, -10, -1, -1, -1, -1, false);
            assertThat(props.heartbeatIntervalSeconds()).isEqualTo(30);
            assertThat(props.eventBufferCapacity()).isEqualTo(1000);
            assertThat(props.eventBufferTtlMinutes()).isEqualTo(60);
            assertThat(props.connectionOutputBufferSize()).isEqualTo(100);
            assertThat(props.maxConnectionsPerUser()).isEqualTo(10);
            assertThat(props.maxConnectionsPerTenant()).isEqualTo(10_000);
            assertThat(props.maxDroppedEventsBeforeDisconnect()).isEqualTo(500);
        }

        @Test
        void preservesExplicitPositiveValues() {
            RealtimeEventProperties props = new RealtimeEventProperties(true, 15, 500, 30, 50, 5, 5000, 250, false);
            assertThat(props.heartbeatIntervalSeconds()).isEqualTo(15);
            assertThat(props.eventBufferCapacity()).isEqualTo(500);
            assertThat(props.eventBufferTtlMinutes()).isEqualTo(30);
            assertThat(props.connectionOutputBufferSize()).isEqualTo(50);
            assertThat(props.maxConnectionsPerUser()).isEqualTo(5);
            assertThat(props.maxConnectionsPerTenant()).isEqualTo(5000);
            assertThat(props.maxDroppedEventsBeforeDisconnect()).isEqualTo(250);
        }

        @Test
        void enabledDefaultIsTrue() {
            assertThat(RealtimeEventProperties.DEFAULT_ENABLED).isTrue();
        }

        @Test
        void preservesEnabledFalse() {
            RealtimeEventProperties props = new RealtimeEventProperties(false, 30, 1000, 60, 100, 10, 10000, 500, false);
            assertThat(props.enabled()).isFalse();
        }

        @Test
        void preservesEnabledTrue() {
            RealtimeEventProperties props = new RealtimeEventProperties(true, 30, 1000, 60, 100, 10, 10000, 500, false);
            assertThat(props.enabled()).isTrue();
        }
    }
}
