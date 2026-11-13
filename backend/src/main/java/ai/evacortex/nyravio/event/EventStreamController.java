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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

@RestController
public class EventStreamController {

    private static final Logger log = LoggerFactory.getLogger(EventStreamController.class);
    private static final String LAST_EVENT_ID_HEADER = "Last-Event-ID";

    private final ConnectionRegistry registry;
    private final EventPublisher publisher;
    private final RealtimeEventProperties properties;

    public EventStreamController(ConnectionRegistry registry,
                                 EventPublisher publisher,
                                 RealtimeEventProperties properties) {
        this.registry = registry;
        this.publisher = publisher;
        this.properties = properties;
    }

    @GetMapping(value = "/api/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return Flux.just(ServerSentEvent.<String>builder()
                    .event("error")
                    .data("{\"message\":\"Unauthorized\"}")
                    .build());
        }

        if (!properties.enabled()) {
            return Flux.just(ServerSentEvent.<String>builder()
                    .event("error")
                    .data("{\"message\":\"Realtime events channel is disabled\"}")
                    .build());
        }

        String connectionId = UUID.randomUUID().toString();
        Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().unicast()
                .onBackpressureBuffer(new LinkedBlockingQueue<>(properties.connectionOutputBufferSize()));

        ConnectionEntry entry;
        try {
            entry = registry.register(
                    claims.tenantId(), claims.subject(), connectionId, sink);
        } catch (ConnectionLimitExceededException e) {
            return Flux.just(ServerSentEvent.<String>builder()
                    .event("error")
                    .data("{\"message\":\"Connection limit exceeded\"}")
                    .build());
        }

        publisher.sendSystemConnected(entry);

        String lastEventId = request.getHeader(LAST_EVENT_ID_HEADER);
        if (lastEventId != null && !lastEventId.isBlank()) {
            try {
                long id = Long.parseLong(lastEventId);
                publisher.replay(claims.tenantId(), id, entry);
            } catch (NumberFormatException e) {
                log.debug("Invalid Last-Event-ID header: {}", lastEventId);
            }
        }

        Flux<ServerSentEvent<String>> heartbeat = Flux.interval(
                        Duration.ofSeconds(properties.heartbeatIntervalSeconds()),
                        Duration.ofSeconds(properties.heartbeatIntervalSeconds()))
                .map(i -> ServerSentEvent.<String>builder().comment("heartbeat").build());

        return Flux.merge(sink.asFlux(), heartbeat)
                .doFinally(signal -> {
                    registry.unregister(claims.tenantId(), connectionId);
                    log.debug("Event stream finalized: tenant={}, user={}, signal={}",
                            claims.tenantId(), claims.subject(), signal);
                });
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
