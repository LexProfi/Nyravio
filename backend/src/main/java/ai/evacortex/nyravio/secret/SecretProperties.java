/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.secret;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.secret")
public record SecretProperties(boolean plainAllowed) {

    public SecretProperties {
        // default: plain allowed (overridden to false in prod profile)
    }
}
