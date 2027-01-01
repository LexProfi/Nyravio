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

import ai.evacortex.nyravio.admin.AdminConfigService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class WebSearchCheckController {
    private final AdminConfigService settings;
    private final WebSearchService service;

    public WebSearchCheckController(AdminConfigService settings, WebSearchService service) {
        this.settings = settings;
        this.service = service;
    }

    record Check(boolean success, String message) {}

    @PostMapping("/api/admin/web-search/check")
    public Check check(@RequestParam String version) {
        var config = service.resolveConfig();
        if (!config.configured() || settings.readEntry(WebSearchConfig.CONFIG_KEY)
                .filter(entry -> version.equals(entry.getRevision())).isEmpty()) {
            return new Check(false, "Reload and verify the saved search settings.");
        }
        try {
            var results = service.check(config);
            return results.isEmpty() ? new Check(false, "No matches. Search could not be verified.")
                    : new Check(true, "Search returned a valid result.");
        } catch (SearchFailure failure) {
            if (failure.kind() == SearchFailure.Kind.SEARXNG_FORBIDDEN) {
                return new Check(false, "SearXNG returned 403. Check access permissions and JSON in search.formats.");
            }
            return new Check(false, failure.getMessage());
        }
    }
}
