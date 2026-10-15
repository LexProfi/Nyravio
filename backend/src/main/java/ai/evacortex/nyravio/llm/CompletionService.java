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

import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class CompletionService {

    private static final Logger log = LoggerFactory.getLogger(CompletionService.class);

    private final ProviderCatalogueService catalogueService;
    private final LlmRouter router;
    private final Map<ProviderType, LlmAdapter> adapters;

    public CompletionService(ProviderCatalogueService catalogueService,
                             LlmRouter router,
                             List<LlmAdapter> adapterList) {
        this.catalogueService = catalogueService;
        this.router = router;
        this.adapters = adapterList != null
                ? Collections.unmodifiableMap(adapterList.stream().collect(
                        Collectors.toMap(LlmAdapter::providerType, Function.identity())))
                : Collections.emptyMap();
        log.info("CompletionService initialized with {} adapter(s): {}",
                adapters.size(), adapters.keySet());
    }

    public Flux<StreamEvent> complete(ChatCompletionRequest request) {
        String tenantId = TenantContext.require();
        List<ProviderConnection> catalogue = catalogueService.getCatalogue();

        ProviderRoute route = router.resolve(request, catalogue, tenantId)
                .orElseThrow(() -> new NoProviderConfiguredException(
                        request.modelIdentifier()));

        LlmAdapter adapter = adapters.get(route.connection().providerType());
        if (adapter == null) {
            throw new NoAdapterConfiguredException(
                    route.connection().providerType());
        }

        log.info("Dispatching completion (model={}, provider={}, connection={})",
                request.modelIdentifier(),
                route.connection().providerType(),
                route.connection().connectionIndex());

        return dispatch(request, route, adapter);
    }

    Flux<StreamEvent> dispatch(ChatCompletionRequest request,
                               ProviderRoute route,
                               LlmAdapter adapter) {
        throw new ProviderUnavailableException(
                "HTTP dispatch not yet implemented for provider: "
                        + route.connection().providerType());
    }
}
