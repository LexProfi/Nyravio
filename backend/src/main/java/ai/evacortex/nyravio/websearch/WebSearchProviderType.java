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
package ai.evacortex.nyravio.websearch;

import java.util.Locale;

public enum WebSearchProviderType {

    TAVILY,
    SEARXNG,
    BRAVE,
    GOOGLE_CSE;

    public String configValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static WebSearchProviderType fromConfig(String value) {
        if (value == null || value.isBlank()) {
            return TAVILY;
        }
        try {
            return valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return TAVILY;
        }
    }
}
