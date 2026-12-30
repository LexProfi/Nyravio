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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.admin.ConfigUpdatedEvent;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
final class ToolPolicyEvents {
    private final EventPublisher events;

    ToolPolicyEvents(EventPublisher events) {
        this.events = events;
    }

    @EventListener
    public void changed(ConfigUpdatedEvent event) {
        if (PersonalToolServerConfigService.CONFIG_KEY.equals(event.getConfigKey())) {
            // Only invalidate local choices. Each waiting user retrieves their own decision status.
            events.publish(event.getTenantId(), "tools.policy_changed", Map.of(), EventTarget.broadcast());
        }
    }
}
