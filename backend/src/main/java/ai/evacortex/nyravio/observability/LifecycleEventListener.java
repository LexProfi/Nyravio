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

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class LifecycleEventListener {

    private static final Logger log = LoggerFactory.getLogger(LifecycleEventListener.class);

    private final AlertWebhookService alertWebhookService;

    public LifecycleEventListener(AlertWebhookService alertWebhookService) {
        this.alertWebhookService = alertWebhookService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        log.info("Application started successfully");
        try {
            alertWebhookService.fire("process.started", Map.of());
        } catch (Exception e) {
            log.warn("Failed to fire startup webhook", e);
        }
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        log.info("Application shutting down");
        try {
            alertWebhookService.fire("process.stopping", Map.of());
        } catch (Exception e) {
            log.warn("Failed to fire shutdown webhook", e);
        }
    }
}
