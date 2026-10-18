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

import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.Optional;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
public class PreferencesAdminController {

    private final UserPreferencesService preferencesService;

    public PreferencesAdminController(UserPreferencesService preferencesService) {
        this.preferencesService = preferencesService;
    }

    @GetMapping("/{userId}/custom-instructions")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<AdminCustomInstructionsResponse> getCustomInstructions(
            @PathVariable String userId,
            Authentication authentication) {
        String tenantId = TenantContext.require();
        String adminId = authentication.getName();

        Optional<String> instructions = preferencesService.getCustomInstructionsForAdmin(
                tenantId, userId, adminId);

        if (instructions.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(new AdminCustomInstructionsResponse(userId, instructions.get()));
    }
}
