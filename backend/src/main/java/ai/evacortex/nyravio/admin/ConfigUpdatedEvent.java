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
package ai.evacortex.nyravio.admin;

import org.springframework.context.ApplicationEvent;

/**
 * Published when an admin configuration entry is written, reset or deleted.
 *
 * <p>Consumers that cache configuration values across requests can listen
 * for this event to invalidate their caches (spec §3.7, §5.5).
 */
public class ConfigUpdatedEvent extends ApplicationEvent {

    private final String tenantId;
    private final String configKey;
    private final Action action;

    public enum Action { UPDATED, DELETED }

    public ConfigUpdatedEvent(Object source, String tenantId, String configKey, Action action) {
        super(source);
        this.tenantId = tenantId;
        this.configKey = configKey;
        this.action = action;
    }

    public String getTenantId() { return tenantId; }
    public String getConfigKey() { return configKey; }
    public Action getAction() { return action; }
}
