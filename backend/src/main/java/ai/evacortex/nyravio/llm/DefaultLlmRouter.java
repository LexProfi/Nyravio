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
package ai.evacortex.nyravio.llm;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class DefaultLlmRouter implements LlmRouter {

    @Override
    public Optional<ProviderRoute> resolve(ChatCompletionRequest request,
                                           List<ProviderConnection> catalogue,
                                           String tenantId) {
        if (catalogue == null || catalogue.isEmpty()) {
            return Optional.empty();
        }

        RoutingHints hints = request.routingHints();
        String correlationId = request.metadata() != null
                ? request.metadata().correlationId() : null;

        String requestedModel = request.modelIdentifier();

        if (hints != null
                && hints.connectionIndex() != null
                && hints.providerType() != null) {
            return catalogue.stream()
                    .filter(ProviderConnection::enabled)
                    .filter(c -> c.connectionIndex() == hints.connectionIndex()
                            && c.providerType() == hints.providerType())
                    .filter(c -> isModelAllowed(c, requestedModel))
                    .findFirst()
                    .map(c -> new ProviderRoute(c, tenantId, correlationId));
        }

        if (hints != null && hints.localFirst()) {
            Optional<ProviderRoute> local = catalogue.stream()
                    .filter(ProviderConnection::enabled)
                    .filter(c -> c.providerType() == ProviderType.LOCAL)
                    .filter(c -> isModelAllowed(c, requestedModel))
                    .findFirst()
                    .map(c -> new ProviderRoute(c, tenantId, correlationId));
            if (local.isPresent()) {
                return local;
            }
        }

        return catalogue.stream()
                .filter(ProviderConnection::enabled)
                .filter(c -> isModelAllowed(c, requestedModel))
                .findFirst()
                .map(c -> new ProviderRoute(c, tenantId, correlationId));
    }

    private static boolean isModelAllowed(ProviderConnection connection, String model) {
        List<String> allowed = connection.allowedModels();
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        if (model == null || model.isBlank()) {
            return true;
        }
        return allowed.contains(model);
    }
}
