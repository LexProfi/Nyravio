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
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.tenant.TenantContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administrative user management endpoints. */
@RestController
@RequestMapping("/api/admin/users")
public class UserAdminController {

    private final UserRepository userRepository;
    private final AccountLockoutService lockoutService;
    private final AuditService auditService;

    public UserAdminController(UserRepository userRepository,
                               AccountLockoutService lockoutService,
                               AuditService auditService) {
        this.userRepository = userRepository;
        this.lockoutService = lockoutService;
        this.auditService = auditService;
    }

    @PostMapping("/{userId}/unlock")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
    @Transactional
    public ResponseEntity<Void> unlockAccount(@PathVariable String userId,
                                              Authentication authentication) {
        String adminTenantId = TenantContext.require();

        var userOpt = userRepository.findById(userId);
        if (userOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        User user = userOpt.get();

        // Cross-tenant isolation: return 404 to avoid revealing existence
        if (!user.getTenantId().equals(adminTenantId)) {
            return ResponseEntity.notFound().build();
        }

        lockoutService.adminUnlock(user);
        userRepository.save(user);

        auditService.record(AuditEntry.builder(adminTenantId, AuditAction.ACCOUNT_UNLOCKED,
                        AuditResourceType.USER)
                .actorId(authentication.getName())
                .resourceId(userId)
                .build());

        return ResponseEntity.noContent().build();
    }
}
