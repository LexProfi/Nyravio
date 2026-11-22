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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.alerting")
public record AlertingProperties(
        String webhookUrl,
        long cooldownSeconds,
        long timeoutSeconds) {

    static final long DEFAULT_COOLDOWN_SECONDS = 300;
    static final long DEFAULT_TIMEOUT_SECONDS = 5;

    public AlertingProperties {
        if (webhookUrl != null && !webhookUrl.isBlank()
                && !webhookUrl.startsWith("http://")
                && !webhookUrl.startsWith("https://")) {
            throw new IllegalArgumentException(
                    "nyravio.alerting.webhook-url must be an HTTP(S) URL: "
                            + webhookUrl);
        }
        if (cooldownSeconds <= 0) {
            cooldownSeconds = DEFAULT_COOLDOWN_SECONDS;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        }
    }
}
