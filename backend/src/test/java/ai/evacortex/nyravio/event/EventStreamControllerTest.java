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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class EventStreamControllerTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";

    @Mock
    private ConnectionRegistry registry;
    @Mock
    private EventPublisher publisher;

    private EventStreamController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 5, 50, 60, 100, 10, 100);
        controller = new EventStreamController(registry, publisher, props);
        request = new MockHttpServletRequest();
    }

    private void authenticateRequest() {
        TokenClaims claims = new TokenClaims(USER, TENANT, Role.USER, TokenType.ACCESS,
                "jti-1", Instant.now().plusSeconds(300));
        request.setAttribute("tokenClaims", claims);
    }

    @Nested
    class Authentication {

        @Test
        void returnsErrorForUnauthenticatedRequest() {
            Flux<ServerSentEvent<String>> result = controller.stream(request);

            StepVerifier.create(result)
                    .assertNext(sse -> {
                        assertThat(sse.event()).isEqualTo("error");
                        assertThat(sse.data()).contains("Unauthorized");
                    })
                    .verifyComplete();
        }

        @Test
        void doesNotRegisterUnauthenticatedConnection() {
            controller.stream(request);
            verify(registry, never()).register(any(), any(), any(), any());
        }
    }

    @Nested
    class DisabledChannel {

        @Test
        void returnsErrorWhenDisabled() {
            RealtimeEventProperties disabledProps = new RealtimeEventProperties(
                    false, 5, 50, 60, 100, 10, 100);
            EventStreamController disabledController =
                    new EventStreamController(registry, publisher, disabledProps);

            authenticateRequest();
            Flux<ServerSentEvent<String>> result = disabledController.stream(request);

            StepVerifier.create(result)
                    .assertNext(sse -> {
                        assertThat(sse.event()).isEqualTo("error");
                        assertThat(sse.data()).contains("disabled");
                    })
                    .verifyComplete();
        }
    }

    @Nested
    class SuccessfulConnection {

        @Test
        void registersConnectionAndSendsConnected() {
            authenticateRequest();
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), any())).thenReturn(entry);

            controller.stream(request);

            verify(registry).register(eq(TENANT), eq(USER), any(), any());
            verify(publisher).sendSystemConnected(entry);
        }

        @Test
        void replaysOnLastEventId() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "42");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher).replay(TENANT, 42L, entry);
        }

        @Test
        void ignoresInvalidLastEventId() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "not-a-number");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher, never()).replay(any(), any(long.class), any());
        }

        @Test
        void ignoresBlankLastEventId() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "  ");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher, never()).replay(any(), any(long.class), any());
        }
    }

    @Nested
    class ConnectionLimit {

        @Test
        void propagatesConnectionLimitException() {
            authenticateRequest();
            doThrow(new ConnectionLimitExceededException("Per-user connection limit exceeded: 10"))
                    .when(registry).register(any(), any(), any(), any());

            try {
                controller.stream(request);
            } catch (ConnectionLimitExceededException e) {
                assertThat(e.getMessage()).contains("Per-user");
            }
        }
    }

    @Nested
    class StreamLifecycle {

        @Test
        void returnsFlux() {
            authenticateRequest();
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), any())).thenReturn(entry);

            Flux<ServerSentEvent<String>> result = controller.stream(request);
            assertThat(result).isNotNull();
        }
    }
}
