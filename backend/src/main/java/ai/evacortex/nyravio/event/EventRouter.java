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

import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.project.ProjectRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.ObjectMapper;

@Service
public class EventRouter {

    private static final Logger log = LoggerFactory.getLogger(EventRouter.class);

    private final ConnectionRegistry registry;
    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final ObjectMapper objectMapper;
    private final int maxDroppedBeforeDisconnect;

    public EventRouter(ConnectionRegistry registry,
                       ProjectRepository projectRepository,
                       ProjectMemberRepository projectMemberRepository,
                       ObjectMapper objectMapper,
                       RealtimeEventProperties properties) {
        this.registry = registry;
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.objectMapper = objectMapper;
        this.maxDroppedBeforeDisconnect = properties.maxDroppedEventsBeforeDisconnect();
    }

    public void route(String tenantId, RealtimeEvent event) {
        Collection<ConnectionEntry> targets = resolveTargets(tenantId, event.target());
        if (targets.isEmpty()) {
            return;
        }

        ServerSentEvent<String> sse = toSse(event);
        for (ConnectionEntry entry : targets) {
            deliver(entry, sse);
        }
    }

    void deliverDirect(ConnectionEntry entry, ServerSentEvent<String> sse) {
        deliver(entry, sse);
    }

    boolean matchesTarget(ConnectionEntry connection, EventTarget target) {
        return switch (target.scope()) {
            case TENANT_BROADCAST -> true;
            case USER_TARGETED -> connection.userId().equals(target.targetId());
            case PROJECT_TARGETED ->
                    resolveProjectMembers(connection.tenantId(), target.targetId())
                            .contains(connection.userId());
        };
    }

    private Collection<ConnectionEntry> resolveTargets(String tenantId, EventTarget target) {
        return switch (target.scope()) {
            case TENANT_BROADCAST -> registry.getByTenant(tenantId);
            case USER_TARGETED -> registry.getByUser(tenantId, target.targetId());
            case PROJECT_TARGETED -> resolveProjectTargets(tenantId, target.targetId());
        };
    }

    private Collection<ConnectionEntry> resolveProjectTargets(String tenantId, String projectId) {
        Set<String> memberUserIds = resolveProjectMembers(tenantId, projectId);
        if (memberUserIds.isEmpty()) {
            return Set.of();
        }

        Collection<ConnectionEntry> tenantConnections = registry.getByTenant(tenantId);
        return tenantConnections.stream()
                .filter(entry -> memberUserIds.contains(entry.userId()))
                .toList();
    }

    private Set<String> resolveProjectMembers(String tenantId, String projectId) {
        Set<String> userIds = new HashSet<>();
        try {
            projectRepository.findByIdAndTenantId(projectId, tenantId)
                    .ifPresent(project -> {
                        userIds.add(project.getOwnerId());
                        userIds.addAll(projectMemberRepository
                                .findAllUserIdsByProjectId(projectId));
                    });
        } catch (Exception e) {
            log.warn("Failed to resolve project members for project {}: {}", projectId, e.getMessage());
        }
        return userIds;
    }

    private void deliver(ConnectionEntry entry, ServerSentEvent<String> sse) {
        ConnectionEntry.EnqueueResult result = entry.tryEnqueueWhileReplaying(sse);
        switch (result) {
            case ENQUEUED -> { /* queued for flush after replay completes */ }
            case ALREADY_LIVE -> emitToSink(entry, sse);
            case OVERFLOW -> {
                // Send system.overflow and close — client will reconnect with Last-Event-ID
                sendOverflowAndClose(entry);
            }
        }
    }

    private void sendOverflowAndClose(ConnectionEntry entry) {
        try {
            ServerSentEvent<String> overflowEvent = ServerSentEvent.<String>builder()
                    .event("system.overflow")
                    .data("{\"reason\":\"pending_queue_overflow\"}")
                    .build();
            entry.sink().tryEmitNext(overflowEvent);
            entry.sink().tryEmitComplete();
        } catch (Exception e) {
            log.debug("Error sending overflow event to {}: {}", entry.connectionId(), e.getMessage());
        }
        registry.unregister(entry.tenantId(), entry.connectionId());
        log.warn("Connection {} overflow during replay — sent system.overflow and disconnected",
                entry.connectionId());
    }

    void emitToSink(ConnectionEntry entry, ServerSentEvent<String> sse) {
        Sinks.EmitResult result = entry.sink().tryEmitNext(sse);
        if (result == Sinks.EmitResult.OK) {
            return;
        }
        if (result == Sinks.EmitResult.FAIL_NON_SERIALIZED) {
            // Single retry for concurrent emission (e.g. system event vs live delivery)
            result = entry.sink().tryEmitNext(sse);
            if (result == Sinks.EmitResult.OK) {
                return;
            }
        }
        if (result == Sinks.EmitResult.FAIL_TERMINATED
                || result == Sinks.EmitResult.FAIL_CANCELLED
                || result == Sinks.EmitResult.FAIL_ZERO_SUBSCRIBER) {
            registry.unregister(entry.tenantId(), entry.connectionId());
        } else if (result == Sinks.EmitResult.FAIL_OVERFLOW
                || result == Sinks.EmitResult.FAIL_NON_SERIALIZED) {
            int dropped = entry.incrementDropped();
            if (dropped >= maxDroppedBeforeDisconnect) {
                log.warn("Disconnecting stale connection {} after {} dropped events",
                        entry.connectionId(), dropped);
                registry.unregister(entry.tenantId(), entry.connectionId());
            } else if (dropped == 1 || dropped % 100 == 0) {
                log.warn("Event dropped for connection {} (total dropped: {}, reason: {})",
                        entry.connectionId(), dropped, result);
            }
        }
    }

    ServerSentEvent<String> toSse(RealtimeEvent event) {
        return ServerSentEvent.<String>builder()
                .id(event.sseId())
                .event(event.type())
                .data(serializePayload(event))
                .build();
    }

    private String serializePayload(RealtimeEvent event) {
        try {
            Map<String, Object> envelope = Map.of(
                    "id", event.sseId(),
                    "type", event.type(),
                    "timestamp", event.timestamp().toString(),
                    "payload", event.payload() != null ? event.payload() : Map.of());
            return objectMapper.writeValueAsString(envelope);
        } catch (Exception e) {
            log.warn("Failed to serialize event payload: {}", e.getMessage());
            return "{\"error\":\"serialization_failed\"}";
        }
    }
}
