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
import tools.jackson.databind.ObjectMapper;

@Service
public class EventRouter {

    private static final Logger log = LoggerFactory.getLogger(EventRouter.class);

    private final ConnectionRegistry registry;
    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final ObjectMapper objectMapper;

    public EventRouter(ConnectionRegistry registry,
                       ProjectRepository projectRepository,
                       ProjectMemberRepository projectMemberRepository,
                       ObjectMapper objectMapper) {
        this.registry = registry;
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.objectMapper = objectMapper;
    }

    public void route(String tenantId, RealtimeEvent event) {
        Collection<ConnectionEntry> targets = resolveTargets(tenantId, event.target());
        if (targets.isEmpty()) {
            return;
        }

        ServerSentEvent<String> sse = toSse(event);
        for (ConnectionEntry entry : targets) {
            deliverToConnection(entry, sse);
        }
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

    /**
     * Deliver an event to a specific connection via its centralized delivery.
     * Handles desynchronization by sending overflow/gap and terminating.
     */
    void deliverToConnection(ConnectionEntry entry, ServerSentEvent<String> sse) {
        ConnectionEntry.DeliveryResult result = entry.deliver(sse);
        switch (result) {
            case OK, QUEUED_FOR_REPLAY -> { /* success */ }
            case TERMINATED -> registry.unregister(entry.tenantId(), entry.connectionId());
            case DESYNCHRONIZED -> handleDesync(entry);
        }
    }

    /**
     * Deliver a control/system event directly (bypasses replay queuing).
     */
    void deliverControl(ConnectionEntry entry, ServerSentEvent<String> sse) {
        ConnectionEntry.DeliveryResult result = entry.deliverControl(sse);
        if (result == ConnectionEntry.DeliveryResult.TERMINATED) {
            registry.unregister(entry.tenantId(), entry.connectionId());
        } else if (result == ConnectionEntry.DeliveryResult.DESYNCHRONIZED) {
            handleDesync(entry);
        }
    }

    private void handleDesync(ConnectionEntry entry) {
        ServerSentEvent<String> overflowEvent = ServerSentEvent.<String>builder()
                .event("system.overflow")
                .data("{\"reason\":\"delivery_overflow\"}")
                .build();
        entry.notifyAndTerminate(overflowEvent, "desynchronized");
        registry.unregister(entry.tenantId(), entry.connectionId());
        log.warn("Connection {} desynchronized — sent overflow and terminated",
                entry.connectionId());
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
