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
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.project.ProjectRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class EventRouterTest {

    private static final String TENANT = "t1";
    private static final String INCARNATION = "abcdef012345";

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectMemberRepository projectMemberRepository;

    private ConnectionRegistry registry;
    private EventRouter router;

    private Sinks.Many<ServerSentEvent<String>> newSink() {
        return Sinks.many().unicast().onBackpressureBuffer();
    }

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 30, 1000, 60, 100, 10, 100, 500, false);
        registry = new ConnectionRegistry(props);
        ObjectMapper mapper = JsonMapper.builder().build();
        router = new EventRouter(registry, projectRepository, projectMemberRepository, mapper, props);
    }

    private RealtimeEvent event(long id, EventTarget target) {
        return new RealtimeEvent(id, INCARNATION + ":" + id, "test.event", Instant.now(),
                Map.of("key", "value"), target);
    }

    /** Register and immediately transition to live mode (skip replay). */
    private ConnectionEntry registerLive(String tenantId, String userId, String connId,
                                         String sessionId, Sinks.Many<ServerSentEvent<String>> sink) {
        ConnectionEntry entry = registry.register(tenantId, userId, connId, sessionId, sink);
        entry.skipReplay();
        return entry;
    }

    @Nested
    class TenantBroadcast {

        @Test
        void routesToAllTenantConnections() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink1);
            registerLive(TENANT, "u2", "c2", "s2", sink2);

            router.route(TENANT, event(1, EventTarget.broadcast()));

            StepVerifier.create(sink1.asFlux().take(1))
                    .assertNext(sse -> {
                        assertThat(sse.id()).isEqualTo(INCARNATION + ":1");
                        assertThat(sse.event()).isEqualTo("test.event");
                        assertThat(sse.data()).contains("\"key\"");
                    })
                    .verifyComplete();

            StepVerifier.create(sink2.asFlux().take(1))
                    .assertNext(sse -> assertThat(sse.id()).isEqualTo(INCARNATION + ":1"))
                    .verifyComplete();
        }

        @Test
        void noOpWhenNoConnections() {
            router.route(TENANT, event(1, EventTarget.broadcast()));
        }

        @Test
        void doesNotCrossTenantBoundary() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registerLive("t1", "u1", "c1", "s1", sink1);
            registerLive("t2", "u2", "c2", "s2", sink2);

            router.route("t1", event(1, EventTarget.broadcast()));

            StepVerifier.create(sink1.asFlux().take(1))
                    .expectNextCount(1)
                    .verifyComplete();

            StepVerifier.create(sink2.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }
    }

    @Nested
    class UserTargeted {

        @Test
        void routesToTargetUserOnly() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink1);
            registerLive(TENANT, "u2", "c2", "s2", sink2);

            router.route(TENANT, event(1, EventTarget.forUser("u1")));

            StepVerifier.create(sink1.asFlux().take(1))
                    .expectNextCount(1)
                    .verifyComplete();

            StepVerifier.create(sink2.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }

        @Test
        void routesToAllConnectionsOfTargetUser() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink1);
            registerLive(TENANT, "u1", "c2", "s1", sink2);

            router.route(TENANT, event(1, EventTarget.forUser("u1")));

            StepVerifier.create(sink1.asFlux().take(1)).expectNextCount(1).verifyComplete();
            StepVerifier.create(sink2.asFlux().take(1)).expectNextCount(1).verifyComplete();
        }

        @Test
        void noOpWhenTargetUserNotConnected() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink);

            router.route(TENANT, event(1, EventTarget.forUser("u2")));

            StepVerifier.create(sink.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }
    }

    @Nested
    class ProjectTargeted {

        @Test
        void routesToProjectMembers() {
            Sinks.Many<ServerSentEvent<String>> sinkOwner = newSink();
            Sinks.Many<ServerSentEvent<String>> sinkMember = newSink();
            Sinks.Many<ServerSentEvent<String>> sinkOutsider = newSink();
            registerLive(TENANT, "owner", "c1", "s1", sinkOwner);
            registerLive(TENANT, "member", "c2", "s2", sinkMember);
            registerLive(TENANT, "outsider", "c3", "s3", sinkOutsider);

            Project project = new Project(TENANT, "owner", "Test", "desc");
            when(projectRepository.findByIdAndTenantId(eq("proj-1"), eq(TENANT)))
                    .thenReturn(Optional.of(project));
            when(projectMemberRepository.findAllUserIdsByProjectId(eq("proj-1")))
                    .thenReturn(List.of("member"));

            router.route(TENANT, event(1, EventTarget.forProject("proj-1")));

            StepVerifier.create(sinkOwner.asFlux().take(1)).expectNextCount(1).verifyComplete();
            StepVerifier.create(sinkMember.asFlux().take(1)).expectNextCount(1).verifyComplete();
            StepVerifier.create(sinkOutsider.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }

        @Test
        void includesProjectOwner() {
            Sinks.Many<ServerSentEvent<String>> sinkOwner = newSink();
            registerLive(TENANT, "owner", "c1", "s1", sinkOwner);

            Project project = new Project(TENANT, "owner", "Test", "desc");
            when(projectRepository.findByIdAndTenantId(any(), any()))
                    .thenReturn(Optional.of(project));
            when(projectMemberRepository.findAllUserIdsByProjectId(any()))
                    .thenReturn(List.of());

            router.route(TENANT, event(1, EventTarget.forProject("proj-1")));

            StepVerifier.create(sinkOwner.asFlux().take(1)).expectNextCount(1).verifyComplete();
        }

        @Test
        void noOpWhenProjectNotFound() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink);

            when(projectRepository.findByIdAndTenantId(any(), any()))
                    .thenReturn(Optional.empty());

            router.route(TENANT, event(1, EventTarget.forProject("unknown")));

            StepVerifier.create(sink.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }

        @Test
        void gracefullyHandlesRepositoryException() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink);

            when(projectRepository.findByIdAndTenantId(any(), any()))
                    .thenThrow(new RuntimeException("DB error"));

            router.route(TENANT, event(1, EventTarget.forProject("proj-1")));

            StepVerifier.create(sink.asFlux().take(1).timeout(java.time.Duration.ofMillis(100)))
                    .expectError()
                    .verify();
        }
    }

    @Nested
    class DeadConnection {

        @Test
        void unregistersTerminatedConnection() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registerLive(TENANT, "u1", "c1", "s1", sink);
            sink.tryEmitComplete();

            router.route(TENANT, event(1, EventTarget.broadcast()));

            assertThat(registry.countByTenant(TENANT)).isZero();
        }
    }

    @Nested
    class Serialization {

        @Test
        void producesCorrectSseFormat() {
            RealtimeEvent re = new RealtimeEvent(42, INCARNATION + ":42", "test.type",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    Map.of("status", "ok"), EventTarget.broadcast());

            ServerSentEvent<String> sse = router.toSse(re);

            assertThat(sse.id()).isEqualTo(INCARNATION + ":42");
            assertThat(sse.event()).isEqualTo("test.type");
            assertThat(sse.data()).contains("\"id\":\"" + INCARNATION + ":42\"");
            assertThat(sse.data()).contains("\"type\":\"test.type\"");
            assertThat(sse.data()).contains("\"status\":\"ok\"");
        }

        @Test
        void handlesNullPayload() {
            RealtimeEvent re = new RealtimeEvent(1, INCARNATION + ":1", "test.type", Instant.now(),
                    null, EventTarget.broadcast());

            ServerSentEvent<String> sse = router.toSse(re);
            assertThat(sse.data()).contains("\"payload\":{}");
        }
    }
}
