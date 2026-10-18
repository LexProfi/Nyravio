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
package ai.evacortex.nyravio.preferences;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.user-preferences")
public record UserPreferencesProperties(
        int maxCustomInstructionsLength
) {

    static final int DEFAULT_MAX_CUSTOM_INSTRUCTIONS_LENGTH = 2000;

    public UserPreferencesProperties {
        if (maxCustomInstructionsLength <= 0) {
            maxCustomInstructionsLength = DEFAULT_MAX_CUSTOM_INSTRUCTIONS_LENGTH;
        }
    }
}
