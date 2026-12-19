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
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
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

    @Mock
    private EventLogSequenceService sequenceService;

    @Mock
    private EventLogRepository eventLogRepository;

    private EventPublisher publisher;

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 30, 50, 60, 100, 10, 100, 500, false);
        ObjectMapper objectMapper = JsonMapper.builder().build();

        // Simulate increasing sequences per tenant
        ConcurrentHashMap<String, AtomicLong> tenantCounters = new ConcurrentHashMap<>();
        lenient().when(sequenceService.nextSequence(any())).thenAnswer(inv -> {
            String tenantId = inv.getArgument(0);
            return tenantCounters.computeIfAbsent(tenantId, k -> new AtomicLong(0))
                    .incrementAndGet();
        });

        publisher = new EventPublisher(router, connectionRegistry, sequenceService,
                eventLogRepository, props, objectMapper, java.util.Optional.empty(),
                org.mockito.Mockito.mock(ai.evacortex.nyravio.tenant.TenantRepository.class),
                org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
    }

    @Nested
    class Publish {

        @Test
        void assignsMonotonicSequenceIds() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);

            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());

            verify(router, times(3)).route(eq(TENANT), captor.capture());
            List<RealtimeEvent> events = captor.getAllValues();
            assertThat(events.get(0).sequenceId()).isPositive();
            assertThat(events.get(1).sequenceId()).isEqualTo(events.get(0).sequenceId() + 1);
            assertThat(events.get(2).sequenceId()).isEqualTo(events.get(1).sequenceId() + 1);
        }

        @Test
        void producesNumericSseIds() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);

            publisher.publish(TENANT, "test.event", Map.of(), EventTarget.broadcast());

            verify(router).route(eq(TENANT), captor.capture());
            RealtimeEvent event = captor.getValue();
            assertThat(event.sseId()).isEqualTo(String.valueOf(event.sequenceId()));
        }

        @Test
        void independentIdSequencesPerTenant() {
            ArgumentCaptor<RealtimeEvent> captor = ArgumentCaptor.forClass(RealtimeEvent.class);

            publisher.publish("t1", "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish("t2", "test.event", Map.of(), EventTarget.broadcast());
            publisher.publish("t1", "test.event", Map.of(), EventTarget.broadcast());

            verify(router, times(3)).route(any(), captor.capture());
            List<RealtimeEvent> events = captor.getAllValues();
            long t1First = events.get(0).sequenceId();
            long t2First = events.get(1).sequenceId();
            long t1Second = events.get(2).sequenceId();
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

            String firstSseId = routedEvents.get(0).sseId();

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.replay(TENANT, firstSseId, connection);

            verify(router, times(2)).deliverControl(eq(connection), any());
        }

        @Test
        void sendsGapWhenIdNotInBuffer() {
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.replay(TENANT, "999", connection);

            verify(router).deliverControl(eq(connection), any());
            verify(router, never()).route(any(), any());
        }

        @Test
        void sendsGapWhenLegacyIncarnationFormat() {
            List<RealtimeEvent> routedEvents = new ArrayList<>();
            doAnswer(inv -> {
                routedEvents.add(inv.getArgument(1));
                return null;
            }).when(router).route(any(), any());

            publisher.publish(TENANT, "e1", Map.of(), EventTarget.broadcast());

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.replay(TENANT, "differentinc:1", connection);

            verify(router).deliverControl(eq(connection), any());
        }

        @Test
        void sendsGapWhenCompositeIdInvalid() {
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.replay(TENANT, "not-valid", connection);

            verify(router).deliverControl(eq(connection), any());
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

            String thirdSseId = routedEvents.get(2).sseId();

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.replay(TENANT, thirdSseId, connection);

            verify(router, times(2)).deliverControl(eq(connection), any());
        }
    }

    @Nested
    class ParseNumericSseId {

        @Test
        void parsesValidNumericId() {
            assertThat(EventPublisher.parseNumericSseId("42")).isEqualTo(42L);
        }

        @Test
        void returnsNullForNullInput() {
            assertThat(EventPublisher.parseNumericSseId(null)).isNull();
        }

        @Test
        void returnsNullForNonNumericInput() {
            assertThat(EventPublisher.parseNumericSseId("abc")).isNull();
        }

        @Test
        void returnsNullForLegacyColonFormat() {
            assertThat(EventPublisher.parseNumericSseId(":42")).isNull();
        }

        @Test
        void returnsNullForEmptyString() {
            assertThat(EventPublisher.parseNumericSseId("")).isNull();
        }

        @Test
        void returnsNullForNonNumericColonFormat() {
            assertThat(EventPublisher.parseNumericSseId("abc:xyz")).isNull();
        }

        @Test
        void returnsNullForZero() {
            assertThat(EventPublisher.parseNumericSseId("0")).isNull();
        }

        @Test
        void returnsNullForNegative() {
            assertThat(EventPublisher.parseNumericSseId("-1")).isNull();
        }

        @Test
        void returnsNullForLegacyIncarnationFormat() {
            assertThat(EventPublisher.parseNumericSseId("abcdef012345:42")).isNull();
        }
    }

    @Nested
    class SystemConnected {

        @Test
        void sendsConnectedEvent() {
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry connection = new ConnectionEntry("c1", TENANT, "u1", "s1", sink);

            publisher.sendSystemConnected(connection);

            verify(router).deliverControl(eq(connection), any());
        }
    }
}
