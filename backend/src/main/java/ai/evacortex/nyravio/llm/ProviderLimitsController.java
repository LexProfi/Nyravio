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

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProviderLimitsController {
    private final CompletionProperties limits;

    public ProviderLimitsController(CompletionProperties limits) {
        this.limits = limits;
    }

    @GetMapping("/api/admin/llm-providers/limits")
    @PreAuthorize("hasAnyRole('ADMIN','SYSTEM_ADMIN')")
    public Map<String, Integer> limits() {
        return Map.of("connect", limits.defaultConnectTimeoutSeconds(), "read", limits.defaultReadTimeoutSeconds());
    }
}
