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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AuthenticationStateValidatorImpl implements AuthenticationStateValidator {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationStateValidatorImpl.class);

    private final TokenRevocationCacheService revocationCache;
    private final SessionExistenceCacheService sessionCache;
    private final SecurityEpochCacheService epochCache;

    public AuthenticationStateValidatorImpl(TokenRevocationCacheService revocationCache,
                                            SessionExistenceCacheService sessionCache,
                                            SecurityEpochCacheService epochCache) {
        this.revocationCache = revocationCache;
        this.sessionCache = sessionCache;
        this.epochCache = epochCache;
    }

    @Override
    public AuthenticationResult validate(TokenClaims claims) {
        try {
            // 1. Revocation check
            if (revocationCache.isRevoked(claims.jti())) {
                return AuthenticationResult.REVOKED;
            }

            // 2. Session existence check (skip for tokens without session binding)
            if (claims.sessionId() != null) {
                if (!sessionCache.isSessionValid(claims.sessionId())) {
                    return AuthenticationResult.SESSION_NOT_FOUND;
                }
            }

            // 3. Security epoch check
            if (!epochCache.isEpochCurrent(claims.subject(), claims.securityEpoch())) {
                return AuthenticationResult.EPOCH_STALE;
            }

            return AuthenticationResult.VALID;
        } catch (Exception ex) {
            log.warn("Authentication state validation failed — rejecting (fail-closed)", ex);
            return AuthenticationResult.INFRASTRUCTURE_ERROR;
        }
    }
}
