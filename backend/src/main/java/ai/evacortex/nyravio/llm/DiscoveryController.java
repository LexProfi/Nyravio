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

import ai.evacortex.nyravio.model.ModelCapacity;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/llm-providers")
@PreAuthorize("hasAnyRole('ADMIN','SYSTEM_ADMIN')")
public class DiscoveryController {
    private final ModelDiscovery discovery;
    private final ProviderCatalogueService catalogue;
    private final ModelCapacity capacity;

    public DiscoveryController(ModelDiscovery discovery, ProviderCatalogueService catalogue, ModelCapacity capacity) {
        this.discovery = discovery;
        this.catalogue = catalogue;
        this.capacity = capacity;
    }

    @GetMapping("/{index}/models")
    public ModelDiscovery.Result models(@PathVariable int index, @RequestParam(defaultValue = "false") boolean ollama,
                                         @RequestParam(required = false) String id, @RequestParam(required = false) String cursor) {
        return catalogue.getCatalogue().stream().filter(c -> c.connectionIndex() == index).findFirst()
                .map(c -> discovery.discover(c, TenantContext.require(), ollama, id, cursor,
                        () -> catalogue.getCatalogue().contains(c)))
                .orElseGet(() -> ModelDiscovery.Result.error("UNAVAILABLE"));
    }

    @GetMapping("/capacity")
    public Map<String, Integer> capacity(@RequestParam(defaultValue = "0") int window,
                                         @RequestParam(required = false) Integer output) {
        if (window < 0 || output != null && output <= 0) throw new IllegalArgumentException("Invalid token limits");
        int effective = capacity.effectiveWindow(window);
        int reserve = capacity.automaticReserve(effective, output);
        return Map.of("global", capacity.effectiveWindow(0), "effective", effective, "reserve", reserve,
                "automaticMaximum", capacity.automaticMaximum(window, output),
                "generationTarget", capacity.generationTarget(), "input", Math.max(0, effective - reserve));
    }
}
