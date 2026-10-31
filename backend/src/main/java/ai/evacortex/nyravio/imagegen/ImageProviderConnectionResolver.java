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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.llm.ProviderCatalogueService;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class ImageProviderConnectionResolver {

    private final ProviderCatalogueService catalogueService;

    public ImageProviderConnectionResolver(
            ProviderCatalogueService catalogueService) {
        this.catalogueService = catalogueService;
    }

    public Optional<ProviderConnection> resolve(String providerName) {
        List<ProviderConnection> catalogue = catalogueService.getCatalogue();

        if ("openai".equals(providerName)) {
            return catalogue.stream()
                    .filter(ProviderConnection::enabled)
                    .filter(c -> c.providerType()
                            == ProviderType.OPENAI_COMPATIBLE)
                    .findFirst();
        }

        return catalogue.stream()
                .filter(ProviderConnection::enabled)
                .filter(c -> hasTag(c, providerName))
                .findFirst()
                .or(() -> catalogue.stream()
                        .filter(ProviderConnection::enabled)
                        .filter(c -> c.providerType()
                                == ProviderType.OPENAI_COMPATIBLE)
                        .findFirst());
    }

    private static boolean hasTag(ProviderConnection c, String tag) {
        return c.tags() != null && c.tags().contains(tag);
    }
}
