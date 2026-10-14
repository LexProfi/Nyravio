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

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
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

    public ApiKeyService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional
    public String generateApiKey(User user, Instant expiresAt) {
        byte[] keyBytes = new byte[KEY_BYTES];
        secureRandom.nextBytes(keyBytes);
        String rawKey = Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes);
        String keyHash = MfaService.sha256(rawKey);

        user.setApiKeyHash(keyHash);
        user.setApiKeyExpiresAt(expiresAt);
        userRepository.save(user);

        log.info("API key generated (userId={})", user.getId());
        return rawKey;
    }

    @Transactional
    public void revokeApiKey(User user) {
        user.setApiKeyHash(null);
        user.setApiKeyExpiresAt(null);
        userRepository.save(user);
        log.info("API key revoked (userId={})", user.getId());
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
