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
package ai.evacortex.nyravio.stt;

import ai.evacortex.nyravio.llm.ProviderCatalogueService;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class SttConnectionResolver {

    private final ProviderCatalogueService catalogueService;

    public SttConnectionResolver(
            ProviderCatalogueService catalogueService) {
        this.catalogueService = catalogueService;
    }

    public Optional<ProviderConnection> resolve(SpeechToTextConfig config) {
        if (config.providerConnectionId().isBlank() || config.whisperEndpoint().isBlank()) {
            return Optional.empty();
        }
        // Indices identify catalogue entries, not positions. Replacing an address
        // requires a new selection even when the index is unchanged.
        var matches = catalogueService.getCatalogue().stream()
                .filter(c -> Integer.toString(c.connectionIndex()).equals(config.providerConnectionId()))
                .limit(2).toList();
        if (matches.size() != 1) return Optional.empty();
        return Optional.of(matches.getFirst())
                .filter(ProviderConnection::enabled)
                .filter(c -> c.providerType() == ProviderType.OPENAI_COMPATIBLE || c.providerType() == ProviderType.LOCAL)
                .filter(c -> config.whisperEndpoint().equals(c.baseUrl()));
    }
}
