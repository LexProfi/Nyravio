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
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiKeyService {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyService.class);
    private static final int KEY_BYTES = 32;

    private final UserRepository userRepository;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ReauthService reauth;
    private final AuditService audit;

    ApiKeyService(UserRepository userRepository, ReauthService reauth, AuditService audit) {
        this.reauth = reauth;
        this.audit = audit;
        this.userRepository = userRepository;
    }

    record Status(boolean hasKey, Instant expiresAt, boolean expired) {}

    Optional<Status> status(TokenClaims claims) {
        return account(claims).map(user -> {
            boolean present = user.getApiKeyHash() != null;
            Instant expiry = user.getApiKeyExpiresAt();
            return new Status(present, expiry, present && expiry != null && expiry.isBefore(Instant.now()));
        });
    }

    @Transactional
    public Optional<ApiKeyResponse> generateApiKey(TokenClaims claims, ApiKeyGenerateRequest request, String address) {
        User user = account(claims).orElse(null);
        if (user == null) return Optional.empty();
        reauth.verifyReauth(user, claims.tenantId(), request.totpCode(), request.recoveryCode(), address);

        byte[] keyBytes = new byte[KEY_BYTES];
        secureRandom.nextBytes(keyBytes);
        String rawKey = Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes);
        String keyHash = MfaService.sha256(rawKey);

        user.setApiKeyHash(keyHash);
        user.setApiKeyExpiresAt(request.expiresAt());
        userRepository.save(user);

        log.info("API key generated (userId={})", user.getId());
        record(claims, AuditAction.API_KEY_GENERATED, address);
        return Optional.of(new ApiKeyResponse(rawKey, request.expiresAt()));
    }

    @Transactional
    public boolean revokeApiKey(TokenClaims claims, String address) {
        User user = account(claims).orElse(null);
        if (user == null) return false;
        user.setApiKeyHash(null);
        user.setApiKeyExpiresAt(null);
        userRepository.save(user);
        log.info("API key revoked (userId={})", user.getId());
        record(claims, AuditAction.API_KEY_REVOKED, address);
        return true;
    }

    private Optional<User> account(TokenClaims claims) {
        return userRepository.findById(claims.subject()).filter(user -> claims.tenantId().equals(user.getTenantId()));
    }

    private void record(TokenClaims claims, AuditAction action, String address) {
        audit.record(AuditEntry.builder(claims.tenantId(), action, AuditResourceType.USER)
                .actorId(claims.subject()).resourceId(claims.subject()).sourceAddress(address).build());
    }

    public User authenticateByApiKey(String rawKey) {
        String keyHash = MfaService.sha256(rawKey);

        var userOpt = userRepository.findByApiKeyHash(keyHash);
        if (userOpt.isEmpty()) {
            return null;
        }

        User user = userOpt.get();
        if (!user.isEnabled()) {
            return null;
        }
        if (user.getApiKeyExpiresAt() != null && Instant.now().isAfter(user.getApiKeyExpiresAt())) {
            return null;
        }

        return user;
    }
}
