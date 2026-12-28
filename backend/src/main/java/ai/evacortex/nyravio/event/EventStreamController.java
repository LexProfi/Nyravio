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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.DeferredResultProcessingInterceptor;
import org.springframework.web.context.request.async.WebAsyncUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.ObjectMapper;

@RestController
public class EventStreamController implements ai.evacortex.nyravio.common.SseTransport {

    private static final Logger log = LoggerFactory.getLogger(EventStreamController.class);
    private static final String LAST_EVENT_ID_HEADER = "Last-Event-ID";

    private final ConnectionRegistry registry;
    private final EventPublisher publisher;
    private final EventRouter router;
    private final RealtimeEventProperties properties;
    private final ObjectMapper objectMapper;

    public EventStreamController(ConnectionRegistry registry,
                                 EventPublisher publisher,
                                 EventRouter router,
                                 RealtimeEventProperties properties,
                                 ObjectMapper objectMapper) {
        this.registry = registry;
        this.publisher = publisher;
        this.router = router;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @GetMapping(value = "/api/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<Flux<ServerSentEvent<String>>> stream(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (!properties.enabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }

        if (registry.isShuttingDown()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }

        String connectionId = UUID.randomUUID().toString();
        String sessionId = claims.sessionId();
        Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast()
                .onBackpressureBuffer(properties.connectionOutputBufferSize());

        ConnectionEntry entry;
        try {
            entry = registry.register(
                    claims.tenantId(), claims.subject(), connectionId, sessionId, sink);
        } catch (SessionRevokedException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        } catch (ConnectionLimitExceededException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }

        try {
            return open(request, claims, entry);
        } catch (RuntimeException | Error failure) {
            // No subscriber exists yet to run doFinally.
            registry.unregister(claims.tenantId(), connectionId);
            throw failure;
        }
    }

    @DeleteMapping("/api/events/stream/{connectionId}")
    public ResponseEntity<Void> close(HttpServletRequest request, @PathVariable UUID connectionId) {
        TokenClaims claims = requireClaims(request);
        if (claims == null || claims.sessionId() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        registry.closeOwned(claims.tenantId(), claims.subject(), claims.sessionId(), connectionId.toString());
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<Flux<ServerSentEvent<String>>> open(
            HttpServletRequest request, TokenClaims claims, ConnectionEntry entry) {
        // The container can complete independently of the reactive subscription.
        // Release the slot even if the publisher never sees another write.
        WebAsyncUtils.getAsyncManager(request).registerDeferredResultInterceptor(entry,
                new DeferredResultProcessingInterceptor() {
                    @Override
                    public <T> void afterCompletion(NativeWebRequest webRequest, DeferredResult<T> result) {
                        registry.unregister(entry.tenantId(), entry.connectionId());
                    }
                });
        publisher.sendSystemConnected(entry);

        // Capture replay watermark and perform replay
        String lastEventId = request.getHeader(LAST_EVENT_ID_HEADER);
        if (lastEventId != null && !lastEventId.isBlank()) {
            long watermark = publisher.latestSequence(claims.tenantId());
            entry.beginReplay(watermark);
            publisher.replay(claims.tenantId(), lastEventId.trim(), entry);
        }

        boolean cleanTransition = entry.transitionToLive(sse ->
                router.deliverToConnection(entry, sse));
        if (!cleanTransition) {
            publisher.sendGapEvent(entry);
        }

        // Heartbeat driven by the connection's independent terminal signal
        AtomicLong heartbeatSeq = new AtomicLong(0);
        Flux<ServerSentEvent<String>> heartbeat = Flux.interval(
                        Duration.ofSeconds(properties.heartbeatIntervalSeconds()),
                        Duration.ofSeconds(properties.heartbeatIntervalSeconds()))
                .map(i -> buildHeartbeat(heartbeatSeq.incrementAndGet()))
                .takeUntilOther(entry.terminationMono());

        Flux<ServerSentEvent<String>> sinkFlux = entry.sink().asFlux();

        Flux<ServerSentEvent<String>> events = Flux.merge(sinkFlux, heartbeat)
                .doFinally(signal -> {
                    // Idempotent: terminate and unregister
                    entry.terminate("stream_finalized:" + signal);
                    registry.unregister(claims.tenantId(), entry.connectionId());
                    log.debug("Event stream finalized: tenant={}, user={}, signal={}",
                            claims.tenantId(), claims.subject(), signal);
                });
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(events);
    }

    private ServerSentEvent<String> buildHeartbeat(long seq) {
        String data;
        try {
            data = objectMapper.writeValueAsString(Map.of(
                    "seq", seq,
                    "timestamp", Instant.now().toString()));
        } catch (Exception e) {
            data = "{\"seq\":" + seq + "}";
        }
        return ServerSentEvent.<String>builder()
                .event("system.heartbeat")
                .data(data)
                .build();
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
