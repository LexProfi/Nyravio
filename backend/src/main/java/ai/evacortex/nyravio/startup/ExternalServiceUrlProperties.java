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
package ai.evacortex.nyravio.startup;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.services")
public record ExternalServiceUrlProperties(
        String retrievalUrl,
        String encoderUrl,
        String extractorUrl,
        String embeddingUrl,
        String defaultProviderUrl,
        boolean allowPrivateNetworks) {

    public ExternalServiceUrlProperties {
        validateUrl(retrievalUrl, "retrieval-url");
        validateUrl(encoderUrl, "encoder-url");
        validateUrl(extractorUrl, "extractor-url");
        validateUrl(embeddingUrl, "embedding-url");
        validateUrl(defaultProviderUrl, "default-provider-url");
    }

    private static void validateUrl(String url, String name) {
        if (url != null && !url.isBlank()
                && !url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException(
                    "nyravio.services." + name + " must be an HTTP(S) URL: " + url);
        }
    }
}
