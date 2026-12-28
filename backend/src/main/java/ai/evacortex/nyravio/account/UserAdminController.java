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
package ai.evacortex.nyravio.account;

import ai.evacortex.nyravio.tenant.TenantContext;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class UserAdminController {

    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @PostMapping
    public ResponseEntity<UserAdminResponse> create(@Valid @RequestBody CreateLocalUser body,
                                                      Authentication authentication) {
        return ResponseEntity.status(201).body(userAdminService.create(
                TenantContext.require(), authentication.getName(), body));
    }

    @GetMapping
    public Page<UserAdminResponse> listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "") String query) {
        String tenantId = TenantContext.require();
        int clampedSize = Math.min(Math.max(size, 1), 200);
        return userAdminService.listUsers(tenantId, Math.max(0, page), clampedSize, query);
    }

    @GetMapping("/{userId}")
    public ResponseEntity<UserAdminResponse> getUser(@PathVariable String userId) {
        String tenantId = TenantContext.require();
        return userAdminService.getUser(tenantId, userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/{userId}")
    public UserAdminResponse updateUser(@PathVariable String userId,
                                        @Valid @RequestBody UpdateUserAdminRequest request,
                                        Authentication authentication) {
        String tenantId = TenantContext.require();
        return userAdminService.updateUser(tenantId, userId, request, authentication.getName());
    }

    @PostMapping("/{userId}/disable")
    public ResponseEntity<Void> disableUser(@PathVariable String userId,
                                            Authentication authentication) {
        String tenantId = TenantContext.require();
        userAdminService.disableUser(tenantId, userId, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/enable")
    public ResponseEntity<Void> enableUser(@PathVariable String userId,
                                           Authentication authentication) {
        String tenantId = TenantContext.require();
        userAdminService.enableUser(tenantId, userId, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{userId}/unlock")
    public ResponseEntity<Void> unlockAccount(@PathVariable String userId,
                                              Authentication authentication) {
        String tenantId = TenantContext.require();
        userAdminService.unlockUser(tenantId, userId, authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
