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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/profile")
public class ProfileController {

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final AccountLockoutService lockoutService;
    private final AuditService auditService;

    public ProfileController(UserRepository userRepository,
                             PasswordService passwordService,
                             AccountLockoutService lockoutService,
                             AuditService auditService) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.lockoutService = lockoutService;
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<ProfileResponse> getProfile(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(ProfileResponse.from(user));
    }

    @PutMapping
    @Transactional
    public ResponseEntity<ProfileResponse> updateProfile(
            @Valid @RequestBody UpdateProfileRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (body.displayName() != null) {
            user.setDisplayName(body.displayName().strip());
        }
        userRepository.save(user);

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.UPDATED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .build());

        return ResponseEntity.ok(ProfileResponse.from(user));
    }

    @PostMapping("/change-password")
    @Transactional
    public ResponseEntity<?> changePassword(
            @Valid @RequestBody ChangePasswordRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (lockoutService.isLocked(user)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (!passwordService.verify(body.currentPassword(), user.getPasswordHash())) {
            lockoutService.recordFailedAttempt(user);
            userRepository.save(user);
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("message", "Current password is incorrect"));
        }

        lockoutService.resetOnSuccess(user);
        userRepository.save(user);

        try {
            String newHash = passwordService.hash(body.newPassword());
            user.setPasswordHash(newHash);
            userRepository.save(user);
        } catch (PasswordPolicyException e) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("message", e.getMessage()));
        }

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.PASSWORD_CHANGED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .sourceAddress(request.getRemoteAddr())
                        .build());

        return ResponseEntity.ok(java.util.Map.of("message", "Password changed successfully"));
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
