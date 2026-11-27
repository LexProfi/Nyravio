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

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AuthenticationStateValidatorImpl implements AuthenticationStateValidator {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationStateValidatorImpl.class);

    private final TokenRevocationCacheService revocationCache;
    private final SessionRepository sessionRepository;
    private final UserRepository userRepository;

    public AuthenticationStateValidatorImpl(TokenRevocationCacheService revocationCache,
                                            SessionRepository sessionRepository,
                                            UserRepository userRepository) {
        this.revocationCache = revocationCache;
        this.sessionRepository = sessionRepository;
        this.userRepository = userRepository;
    }

    @Override
    public AuthenticationResult validate(TokenClaims claims) {
        try {
            // Tier 1: positive-only fast reject from local revocation cache.
            // A positive "revoked" answer is always authoritative because
            // revocations are never un-revoked.
            if (revocationCache.isRevokedPositiveOnly(claims.jti())) {
                return AuthenticationResult.REVOKED;
            }

            // Tier 2: single authoritative DB query that checks session validity,
            // token revocation, user enabled status, and security epoch atomically.
            if (claims.sessionId() == null) {
                // Legacy tokens without session binding — full revocation check + epoch.
                // No authoritative session query available, so check revocation via
                // the standard cache (which falls through to DB when exhausted).
                if (revocationCache.isRevoked(claims.jti())) {
                    return AuthenticationResult.REVOKED;
                }
                Optional<Long> dbEpoch = userRepository.findSecurityEpochById(claims.subject());
                if (dbEpoch.isEmpty()) {
                    return AuthenticationResult.EPOCH_STALE;
                }
                return claims.securityEpoch() == dbEpoch.get()
                        ? AuthenticationResult.VALID : AuthenticationResult.EPOCH_STALE;
            }

            Optional<AuthoritativeSessionCheck> result = sessionRepository.findAuthoritativeState(
                    claims.sessionId(), claims.subject(), claims.tenantId(), claims.jti());
            if (result.isEmpty()) {
                return AuthenticationResult.SESSION_NOT_FOUND;
            }
            if (!result.get().getEnabled()) {
                return AuthenticationResult.EPOCH_STALE;
            }
            if (claims.securityEpoch() != result.get().getEpoch()) {
                return AuthenticationResult.EPOCH_STALE;
            }
            return AuthenticationResult.VALID;
        } catch (Exception ex) {
            log.warn("Authentication state validation failed — rejecting (fail-closed)", ex);
            return AuthenticationResult.INFRASTRUCTURE_ERROR;
        }
    }
}
