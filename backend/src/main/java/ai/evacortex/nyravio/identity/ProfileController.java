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
import ai.evacortex.nyravio.preferences.UserPreferencesService;
import ai.evacortex.nyravio.upload.FileUploadResponse;
import ai.evacortex.nyravio.upload.FileUploadService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/user/profile")
public class ProfileController {

    private static final long MAX_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp");

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final AccountLockoutService lockoutService;
    private final AuditService auditService;
    private final FileUploadService fileUploadService;
    private final UserPreferencesService preferencesService;
    private final SessionService sessionService;
    private final SecurityEpochCacheService epochCache;

    public ProfileController(UserRepository userRepository,
                             PasswordService passwordService,
                             AccountLockoutService lockoutService,
                             AuditService auditService,
                             FileUploadService fileUploadService,
                             UserPreferencesService preferencesService,
                             SessionService sessionService,
                             SecurityEpochCacheService epochCache) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.lockoutService = lockoutService;
        this.auditService = auditService;
        this.fileUploadService = fileUploadService;
        this.preferencesService = preferencesService;
        this.sessionService = sessionService;
        this.epochCache = epochCache;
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

        userRepository.incrementSecurityEpoch(user.getId());
        evictEpochCacheAfterCommit(user.getId());
        sessionService.revokeAllForUser(user.getId(), claims.tenantId());

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.PASSWORD_CHANGED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .sourceAddress(request.getRemoteAddr())
                        .build());

        return ResponseEntity.ok(java.util.Map.of("message", "Password changed successfully"));
    }

    @PostMapping("/avatar")
    @Transactional
    public ResponseEntity<?> uploadAvatar(
            @RequestPart("file") MultipartFile file,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (file.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("message", "File is empty"));
        }
        if (file.getSize() > MAX_AVATAR_BYTES) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("message", "Avatar must be under 2 MB"));
        }
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_IMAGE_TYPES.contains(contentType)) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("message", "Only JPEG, PNG, GIF, and WebP images are allowed"));
        }

        FileUploadResponse uploaded = fileUploadService.upload(
                file, claims.tenantId(), claims.subject());

        user.setAvatarFileId(uploaded.id());
        userRepository.save(user);

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.UPDATED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .details("{\"action\":\"avatar_uploaded\"}")
                        .build());

        return ResponseEntity.ok(ProfileResponse.from(user));
    }

    @DeleteMapping("/avatar")
    @Transactional
    public ResponseEntity<ProfileResponse> deleteAvatar(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        user.setAvatarFileId(null);
        userRepository.save(user);

        return ResponseEntity.ok(ProfileResponse.from(user));
    }

    /**
     * Exports all user data as a JSON document. This is a synchronous operation
     * that gathers profile, preferences, and account metadata.
     */
    @GetMapping("/data-export")
    @Transactional(readOnly = true)
    public ResponseEntity<?> exportData(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Map<String, Object> export = new LinkedHashMap<>();
        export.put("exportedAt", Instant.now().toString());
        export.put("version", 1);

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("id", user.getId());
        profile.put("email", user.getEmail());
        profile.put("displayName", user.getDisplayName());
        profile.put("role", user.getRole().name());
        profile.put("mfaEnabled", user.isMfaEnabled());
        profile.put("createdAt", user.getCreatedAt() != null ? user.getCreatedAt().toString() : null);
        export.put("profile", profile);

        var prefs = preferencesService.getPreferences(claims.tenantId(), claims.subject());
        export.put("preferences", prefs.orElse(null));

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.EXPORTED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .build());

        return ResponseEntity.ok(export);
    }

    /**
     * Initiates account deletion by disabling the account. Requires password
     * confirmation. The account enters a grace period during which it can be
     * recovered by re-enabling.
     */
    @PostMapping("/delete-account")
    @Transactional
    public ResponseEntity<?> deleteAccount(
            @Valid @RequestBody DeleteAccountRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !claims.tenantId().equals(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (!passwordService.verify(body.password(), user.getPasswordHash())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Incorrect password"));
        }

        user.setEnabled(false);
        userRepository.save(user);

        userRepository.incrementSecurityEpoch(claims.subject());
        evictEpochCacheAfterCommit(claims.subject());
        sessionService.revokeAllForUser(claims.subject(), claims.tenantId());

        auditService.record(
                AuditEntry.builder(claims.tenantId(), AuditAction.DELETED, AuditResourceType.USER)
                        .actorId(claims.subject())
                        .resourceId(claims.subject())
                        .details("{\"action\":\"account_deletion_requested\"}")
                        .build());

        return ResponseEntity.ok(Map.of(
                "message", "Account scheduled for deletion",
                "gracePeriodDays", 30));
    }

    private void evictEpochCacheAfterCommit(String userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    epochCache.evict(userId);
                }
            });
        } else {
            epochCache.evict(userId);
        }
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
