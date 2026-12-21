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

import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.upload.FileUploadService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

    private final ProfileService profiles;
    private final AccountSecurityService security;

    ProfileController(ProfileService profiles, AccountSecurityService security) {
        this.profiles = profiles;
        this.security = security;
    }

    @GetMapping
    public ResponseEntity<ProfileResponse> getProfile(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(profiles.get(claims));
    }

    @PutMapping
    public ResponseEntity<ProfileResponse> updateProfile(
            @Valid @RequestBody UpdateProfileRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(profiles.update(claims, body.displayName()));
    }

    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(
            @Valid @RequestBody ChangePasswordRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(security.changePassword(claims, body, request.getRemoteAddr()),
                Map.of("message", "Password changed successfully"));
    }

    @PostMapping("/avatar")
    public ResponseEntity<?> uploadAvatar(
            @RequestPart("file") MultipartFile file,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var source = new FileUploadService.Source(file.getOriginalFilename(), file.getSize(), file::getBytes);
        try {
            return respond(profiles.uploadAvatar(claims, source, file.getContentType()));
        } catch (ProfileService.InvalidAvatar rejected) {
            return ResponseEntity.badRequest().body(Map.of("message", rejected.getMessage()));
        }
    }

    @DeleteMapping("/avatar")
    public ResponseEntity<ProfileResponse> deleteAvatar(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(profiles.deleteAvatar(claims));
    }

    @GetMapping("/data-export")
    public ResponseEntity<?> exportData(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(profiles.exportData(claims));
    }

    @PostMapping("/delete-account")
    public ResponseEntity<?> deleteAccount(
            @Valid @RequestBody DeleteAccountRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(security.deleteAccount(claims, body.password()),
                Map.of("message", "Account scheduled for deletion", "gracePeriodDays", 30));
    }

    private static ResponseEntity<?> respond(AccountSecurityService.Result result, Map<String, Object> success) {
        return switch (result) {
            case AccountSecurityService.Denied ignored -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            case AccountSecurityService.Invalid invalid -> ResponseEntity.badRequest()
                    .body(Map.of("message", invalid.reason()));
            case AccountSecurityService.Changed ignored -> ResponseEntity.ok(success);
        };
    }

    private static <T> ResponseEntity<T> respond(Optional<T> result) {
        return result.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
