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
package ai.evacortex.nyravio.observability;

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class AlertWebhookService {

    private static final Logger log = LoggerFactory.getLogger(AlertWebhookService.class);
    private static final int INITIAL_PAYLOAD_CAPACITY = 256;
    private static final int FIRST_PRINTABLE_ASCII = 0x20;

    private final AlertingProperties properties;
    private final HttpClient httpClient;
    private final OutboundEndpointValidator endpointValidator;
    private final ConcurrentHashMap<String, Instant> lastFiredByEvent = new ConcurrentHashMap<>();
    private final String instanceId;

    @Autowired
    public AlertWebhookService(AlertingProperties properties,
                               OutboundEndpointValidator endpointValidator) {
        this(properties, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), endpointValidator);
    }

    AlertWebhookService(AlertingProperties properties, HttpClient httpClient,
                        OutboundEndpointValidator endpointValidator) {
        this.properties = properties;
        this.httpClient = httpClient;
        this.endpointValidator = endpointValidator;
        String hostname = System.getenv("HOSTNAME");
        this.instanceId = (hostname != null && !hostname.isBlank()) ? hostname : "unknown";
    }

    public void fire(String eventType, Map<String, Object> details) {
        if (properties.webhookUrl() == null || properties.webhookUrl().isBlank()) {
            return;
        }
        try {
            endpointValidator.validate(properties.webhookUrl());
        } catch (IllegalArgumentException e) {
            log.warn("Alert webhook URL rejected by SSRF validation, skipping");
            return;
        }

        Instant now = Instant.now();
        AtomicBoolean suppressed = new AtomicBoolean(false);

        lastFiredByEvent.compute(eventType, (key, lastFired) -> {
            if (lastFired != null
                    && Duration.between(lastFired, now).getSeconds() < properties.cooldownSeconds()) {
                suppressed.set(true);
                return lastFired;
            }
            return now;
        });

        if (suppressed.get()) {
            log.debug("Alert {} suppressed by cooldown", eventType);
            return;
        }

        String payload = buildPayload(eventType, now, details);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.webhookUrl()))
                    .timeout(Duration.ofSeconds(properties.timeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            httpClient.sendAsync(request, BoundedBodyHandler.ofString(1_048_576))
                    .thenAccept(response -> {
                        if (response.statusCode() >= 400) {
                            log.warn("Alert webhook delivery returned status {}: event={}",
                                    response.statusCode(), eventType);
                        }
                    })
                    .exceptionally(e -> {
                        log.warn("Alert webhook delivery failed: event={}", eventType, e);
                        return null;
                    });
        } catch (Exception e) {
            log.warn("Alert webhook delivery failed: event={}", eventType, e);
        }
    }

    private String buildPayload(String eventType, Instant timestamp, Map<String, Object> details) {
        StringBuilder sb = new StringBuilder(INITIAL_PAYLOAD_CAPACITY);
        sb.append("{\"event\":\"").append(escapeJson(eventType))
                .append("\",\"timestamp\":\"").append(escapeJson(timestamp.toString()))
                .append("\",\"instanceId\":\"").append(escapeJson(instanceId))
                .append("\"");
        if (details != null && !details.isEmpty()) {
            sb.append(",\"details\":{");
            boolean first = true;
            for (Map.Entry<String, Object> entry : details.entrySet()) {
                if (!first) {
                    sb.append(",");
                }
                sb.append("\"").append(escapeJson(entry.getKey())).append("\":\"")
                        .append(escapeJson(String.valueOf(entry.getValue()))).append("\"");
                first = false;
            }
            sb.append("}");
        }
        sb.append("}");
        return sb.toString();
    }

    static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < FIRST_PRINTABLE_ASCII) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

}
