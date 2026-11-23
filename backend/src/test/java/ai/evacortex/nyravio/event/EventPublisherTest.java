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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class EventPublisherTest {

    private static final String TENANT = "t1";

    @Mock
    private EventRouter router;

    @Mock
    private ConnectionRegistry connectionRegistry;

    private EventPublisher publisher;

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 30, 50, 60, 100, 10, 100, 500);
        ObjectMapper objectMapper = JsonMapper.builder().build();
        publisher = new EventPublisher(router, connectionRegistry, props, objectMapper);
    }

    @Nested
    class Publish {

        @Test
        void assignsMonotonicIds() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);

            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());

            verify(router, times(3)).route(eq(TENANT), captor.capture());
            List<RealtimeEvent> events = captor.getAllValues();
            assertThat(events.get(0).id()).isPositive();
            assertThat(events.get(1).id()).isEqualTo(events.get(0).id() + 1);
            assertThat(events.get(2).id()).isEqualTo(events.get(1).id() + 1);
        }

        @Test
        void independentIdSequencesPerTenant() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);

            publisher.publish("t1", "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish("t2", "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish("t1", "test.event", Map.of(), EventTarget.broadcast());

            verify(router, times(3)).route(any(), captor.capture());
            List<RealtimeEvent> events = captor.getAllValues();
            long t1First = events.get(0).id();
            long t2First = events.get(1).id();
            long t1Second = events.get(2).id();
            assertThat(t1First).isPositive();
            assertThat(t2First).isPositive();
            assertThat(t1Second).isEqualTo(t1First + 1);
        }

        @Test
        void setsTimestamp() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());

            verify(router).route(eq(TENANT), captor.capture());
            assertThat(captor.getValue().timestamp()).isNotNull();
        }

        @Test
        void preservesPayload() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);
            Map<String, Object> payload = Map.of("documentId", "doc-1", "status", "completed");
            publisher.publish(TENANT, "ingestion.completed", payload, EventTarget.forUser("u1"));

            verify(router).route(eq(TENANT), captor.capture());
            assertThat(captor.getValue().type()).isEqualTo("ingestion.completed");
            assertThat(captor.getValue().payload()).isEqualTo(payload);
            assertThat(captor.getValue().target().scope()).isEqualTo(EventScope.USER_TARGETED);
        }

        @Test
        void routesViaRouter() {
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());
            verify(router).route(eq(TENANT), any(RealtimeEvent.class));
        }
    }

    @Nested
    class Replay {

        @Test
        void replaysBufferedEvents() {
            List<RealtimeEvent> routedEvents = new ArrayList<>();
            doAnswer(inv -> {
                routedEvents.add(inv.getArgument(1));
                return null;
            }).when(router).route(any(), any());
            lenient().when(router.matchesTarget(any(), any())).thenReturn(true);
            lenient().when(router.toSse(any())).thenReturn(
                    ServerSentEvent.<String>builder().data("{}").build());

            publisher.publish(TENANT, "e1", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "e2", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "e3", Map.of(), EventTarget.broadcast());

            long firstId = routedEvents.get(0).id();

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", sink);

            publisher.replay(TENANT, firstId, connection);

            verify(router, times(2)).deliverDirect(eq(connection), any());
        }

        @Test
        void sendsGapWhenIdNotInBuffer() {
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", sink);

            publisher.replay(TENANT, 999, connection);

            verify(router).deliverDirect(eq(connection), any());
            verify(router, never()).route(any(), any());
        }

        @Test
        void replaysFromCorrectPosition() {
            List<RealtimeEvent> routedEvents = new ArrayList<>();
            doAnswer(inv -> {
                routedEvents.add(inv.getArgument(1));
                return null;
            }).when(router).route(any(), any());
            lenient().when(router.matchesTarget(any(), any())).thenReturn(true);
            lenient().when(router.toSse(any())).thenReturn(
                    ServerSentEvent.<String>builder().data("{}").build());

            for (int i = 0; i < 5; i++) {
                publisher.publish(TENANT, "e" + i, Map.of(), EventTarget.broadcast());
            }

            long thirdId = routedEvents.get(2).id();

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", sink);

            publisher.replay(TENANT, thirdId, connection);

            verify(router, times(2)).deliverDirect(eq(connection), any());
        }
    }

    @Nested
    class SystemConnected {

        @Test
        void sendsConnectedEvent() {
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", sink);

            publisher.sendSystemConnected(connection);

            verify(router).deliverDirect(eq(connection), any());
        }
    }
}
