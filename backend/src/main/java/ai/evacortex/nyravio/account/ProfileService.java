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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.preferences.UserPreferencesService;
import ai.evacortex.nyravio.upload.FileUploadService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProfileService {
    private static final long MAX_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp");

    static class InvalidAvatar extends RuntimeException {
        InvalidAvatar(String message) {
            super(message);
        }
    }

    private final UserRepository users;
    private final FileUploadService uploads;
    private final UserPreferencesService preferencesService;
    private final AuditService audit;

    ProfileService(UserRepository users, FileUploadService uploads,
                   UserPreferencesService preferencesService, AuditService audit) {
        this.users = users;
        this.uploads = uploads;
        this.preferencesService = preferencesService;
        this.audit = audit;
    }

    Optional<ProfileResponse> get(TokenClaims claims) {
        return account(claims).map(ProfileResponse::from);
    }

    @Transactional
    public Optional<ProfileResponse> update(TokenClaims claims, String displayName) {
        return account(claims).map(user -> {
            if (displayName != null) user.setDisplayName(displayName.strip());
            users.save(user);
            record(claims, AuditAction.UPDATED, null);
            return ProfileResponse.from(user);
        });
    }

    @Transactional
    public Optional<ProfileResponse> uploadAvatar(TokenClaims claims, FileUploadService.Source file, String contentType) {
        User user = account(claims).orElse(null);
        if (user == null) return Optional.empty();
        if (file.size() == 0) throw new InvalidAvatar("File is empty");
        if (file.size() > MAX_AVATAR_BYTES) throw new InvalidAvatar("Avatar must be under 2 MB");
        if (contentType == null || !ALLOWED_IMAGE_TYPES.contains(contentType)) {
            throw new InvalidAvatar("Only JPEG, PNG, GIF, and WebP images are allowed");
        }
        var uploaded = uploads.uploadFile(file, claims.tenantId(), claims.subject());
        user.setAvatarFileId(uploaded.id());
        users.save(user);
        record(claims, AuditAction.UPDATED, "{\"action\":\"avatar_uploaded\"}");
        return Optional.of(ProfileResponse.from(user));
    }

    @Transactional
    public Optional<ProfileResponse> deleteAvatar(TokenClaims claims) {
        return account(claims).map(user -> {
            user.setAvatarFileId(null);
            users.save(user);
            return ProfileResponse.from(user);
        });
    }

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> exportData(TokenClaims claims) {
        User user = account(claims).orElse(null);
        if (user == null) return Optional.empty();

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

        record(claims, AuditAction.EXPORTED, null);
        return Optional.of(export);
    }

    private Optional<User> account(TokenClaims claims) {
        return users.findById(claims.subject()).filter(user -> claims.tenantId().equals(user.getTenantId()));
    }

    private void record(TokenClaims claims, AuditAction action, String details) {
        audit.record(AuditEntry.builder(claims.tenantId(), action, AuditResourceType.USER)
                .actorId(claims.subject()).resourceId(claims.subject()).details(details).build());
    }
}
