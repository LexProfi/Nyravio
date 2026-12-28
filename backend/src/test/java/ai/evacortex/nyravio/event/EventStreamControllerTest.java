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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

@ExtendWith(MockitoExtension.class)
class EventStreamControllerTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String SESSION = "s1";

    @Mock
    private ConnectionRegistry registry;
    @Mock
    private EventPublisher publisher;
    @Mock
    private EventRouter router;

    private EventStreamController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 5, 50, 60, 100, 10, 100, 500, false);
        controller = new EventStreamController(registry, publisher, router, props,
                tools.jackson.databind.json.JsonMapper.builder().build());
        request = new MockHttpServletRequest();
    }

    private void authenticateRequest() {
        TokenClaims claims = new TokenClaims(USER, TENANT, Role.USER, TokenType.ACCESS,
                "jti-1", Instant.now().plusSeconds(300), 0, SESSION);
        request.setAttribute("tokenClaims", claims);
    }

    @Nested
    class Authentication {

        @Test
        void returnsUnauthorizedForUnauthenticatedRequest() {
            ResponseEntity<Flux<ServerSentEvent<String>>> result = controller.stream(request);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(result.getBody()).isNull();
        }

        @Test
        void doesNotRegisterUnauthenticatedConnection() {
            controller.stream(request);
            verify(registry, never()).register(any(), any(), any(), any(), any());
        }
    }

    @Nested
    class DisabledChannel {

        @Test
        void returnsServiceUnavailableWhenDisabled() {
            RealtimeEventProperties disabledProps = new RealtimeEventProperties(
                    false, 5, 50, 60, 100, 10, 100, 500, false);
            EventStreamController disabledController =
                    new EventStreamController(registry, publisher, router, disabledProps,
                            tools.jackson.databind.json.JsonMapper.builder().build());

            authenticateRequest();
            ResponseEntity<Flux<ServerSentEvent<String>>> result = disabledController.stream(request);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(result.getBody()).isNull();
        }
    }

    @Nested
    class SuccessfulConnection {

        @Test
        void registersConnectionAndSendsConnected() {
            authenticateRequest();
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);

            controller.stream(request);

            verify(registry).register(eq(TENANT), eq(USER), any(), eq(SESSION), any());
            verify(publisher).sendSystemConnected(entry);
        }

        @Test
        void replaysOnLastEventId() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "abcdef012345:42");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher).replay(TENANT, "abcdef012345:42", entry);
        }

        @Test
        void passesCompositeIdToPublisher() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "not-valid-but-parsed-by-publisher");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher).replay(eq(TENANT), eq("not-valid-but-parsed-by-publisher"), eq(entry));
        }

        @Test
        void ignoresBlankLastEventId() {
            authenticateRequest();
            request.addHeader("Last-Event-ID", "  ");

            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);

            controller.stream(request);

            verify(publisher, never()).replay(any(), any(String.class), any());
        }
    }

    @Nested
    class ConnectionLimit {

        @Test
        void returnsTooManyRequestsOnConnectionLimit() {
            authenticateRequest();
            doThrow(new ConnectionLimitExceededException("Per-user connection limit exceeded: 10"))
                    .when(registry).register(any(), any(), any(), any(), any());

            ResponseEntity<Flux<ServerSentEvent<String>>> result = controller.stream(request);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(result.getBody()).isNull();
        }
    }

    @Nested
    class StreamLifecycle {

        @Test
        void handshakeFailureReleasesRegistrationBeforeFluxIsReturned() {
            authenticateRequest();
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);
            doThrow(new IllegalStateException("Handshake failed")).when(publisher).sendSystemConnected(entry);

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.stream(request))
                    .isInstanceOf(IllegalStateException.class).hasMessage("Handshake failed");
            verify(registry).unregister(eq(TENANT), any());
        }

        @Test
        void returnsOkWithFluxBody() {
            authenticateRequest();
            Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().onBackpressureBuffer();
            ConnectionEntry entry = new ConnectionEntry("c1", TENANT, USER, SESSION, sink);
            when(registry.register(eq(TENANT), eq(USER), any(), eq(SESSION), any())).thenReturn(entry);

            ResponseEntity<Flux<ServerSentEvent<String>>> result = controller.stream(request);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(result.getBody()).isNotNull();
        }
    }
}
