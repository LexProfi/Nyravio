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
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionAuthenticationService {
    private static final Logger log = LoggerFactory.getLogger(SessionAuthenticationService.class);

    private final UserRepository userRepository;
    private final TokenService tokenService;
    private final TokenRevocationRepository revocationRepository;
    private final SessionService sessionService;
    private final IdentityProperties identityProperties;
    private final AuditService auditService;

    SessionAuthenticationService(
            UserRepository userRepository,
            TokenService tokenService,
            TokenRevocationRepository revocationRepository,
            SessionService sessionService,
            IdentityProperties identityProperties,
            AuditService auditService) {
        this.userRepository = userRepository;
        this.tokenService = tokenService;
        this.revocationRepository = revocationRepository;
        this.sessionService = sessionService;
        this.identityProperties = identityProperties;
        this.auditService = auditService;
    }

    enum LogoutResult { DENIED, PRESERVE_COOKIE, CLEAR_COOKIE }

    @Transactional
    public SignInResult refresh(String refreshToken, String expectedSession) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }
        TokenClaims claims = tokenService.validate(refreshToken);
        if (claims == null || claims.tokenType() != TokenType.REFRESH) {
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        if (revocationRepository.existsByJti(claims.jti())) {
            log.debug("Refresh rejected: token revoked (jti={})", claims.jti());
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        // Session identity guard — prevent cross-session rotation
        // when the browser's cookie changed between tabs. The header is optional;
        // omitting it preserves backward compatibility (initialization, legacy clients).
        if (expectedSession != null && !expectedSession.isBlank()
                && !expectedSession.equals(claims.sessionId())) {
            log.debug("Refresh rejected: session identity mismatch (expected={}, cookie={})",
                    expectedSession, claims.sessionId());
            return SignInResult.Rejection.SESSION_MISMATCH;
        }

        // Generate JTIs upfront so rotation can record them before token issuance.
        String newAccessJti = UUID.randomUUID().toString();
        String newRefreshJti = UUID.randomUUID().toString();

        Instant newRefreshExpiresAt = Instant.now().plusSeconds(identityProperties.refreshTokenSeconds());

        // Rotate first — acquires pessimistic lock on the session row and
        // returns the authoritative session ID. Within this @Transactional
        // scope the lock persists until the method returns.
        Optional<String> sessionIdOpt = sessionService.rotateSessionTokens(
                claims.jti(), newRefreshJti, newAccessJti,
                claims.tenantId(), claims.subject(), claims.expiresAt(),
                newRefreshExpiresAt);
        if (sessionIdOpt.isEmpty()) {
            log.debug("Refresh rejected: session not found or already rotated (jti={})", claims.jti());
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        // Re-read user AFTER rotation to close the TOCTOU window.
        // The session lock is held in this transaction so the user state
        // we read here is consistent with the rotation outcome.
        // Throw instead of returning a rejection so the transaction rolls back,
        // preventing orphaned rotated credentials.
        var userOpt = userRepository.findById(claims.subject());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()) {
            throw new RefreshRejectedException("user not found or disabled");
        }

        User user = userOpt.get();

        if (claims.securityEpoch() != user.getSecurityEpoch()) {
            log.debug("Refresh rejected: stale security epoch (token={}, db={})",
                    claims.securityEpoch(), user.getSecurityEpoch());
            throw new RefreshRejectedException("stale security epoch");
        }

        if (!claims.tenantId().equals(user.getTenantId())) {
            log.debug("Refresh rejected: tenant mismatch (token={}, user={})",
                    claims.tenantId(), user.getTenantId());
            throw new RefreshRejectedException("tenant mismatch");
        }

        // Issue tokens with fresh security epoch from the post-rotation read.
        TokenPair tokens = tokenService.issueTokens(user.getId(), user.getTenantId(),
                user.getRole(), user.getSecurityEpoch(), sessionIdOpt.get(),
                newAccessJti, newRefreshJti);

        return new SignInResult.Granted(tokens, sessionIdOpt.get(), user, null);
    }

    @Transactional
    public LogoutResult logout(String targetSessionId, TokenClaims bearerClaims,
                               String refreshToken, String sourceAddress) {
        TokenClaims refreshClaims = validateRefreshToken(refreshToken);
        // Determine the effective claims for this logout operation.
        // Session ID is a non-secret identifier, not a credential — knowing
        // it alone does not authorize revocation.
        TokenClaims effectiveClaims;
        if (targetSessionId != null && !targetSessionId.isBlank()) {
            // Explicit target: at least one credential must reference this
            // specific session. Reject when credentials are absent or
            // reference a different session — never revoke the wrong session
            // and never revoke without authorization.
            effectiveClaims = resolveAuthorizedClaimsForTarget(
                    targetSessionId, bearerClaims, refreshClaims);
            if (effectiveClaims == null) {
                log.debug("Logout denied: no credential authorizes target session (target={})",
                        targetSessionId);
                return LogoutResult.DENIED;
            }
        } else {
            // No explicit target: Bearer takes priority (backward compat).
            effectiveClaims = resolveLogoutClaims(bearerClaims, refreshClaims);
        }

        // Determine whether the cookie references a different session that
        // must be preserved. When the effective session and the cookie
        // session diverge, the cookie belongs to a newer (or different)
        // session and its cookie must not be cleared.
        boolean preserveCookie = refreshClaims != null && effectiveClaims != null
                && refreshClaims.sessionId() != null && effectiveClaims.sessionId() != null
                && !effectiveClaims.sessionId().equals(refreshClaims.sessionId());

        if (effectiveClaims != null) {
            // Revoke the Bearer JTI if it differs from the effective JTI AND
            // belongs to the same session. When the Bearer references a
            // different session (e.g. target A via cookie, Bearer belongs
            // to session B), revoking the Bearer JTI would damage session B
            // — which is not the logout target.
            if (bearerClaims != null && !bearerClaims.jti().equals(effectiveClaims.jti())
                    && Objects.equals(bearerClaims.sessionId(), effectiveClaims.sessionId())) {
                revocationRepository.save(new TokenRevocation(
                        bearerClaims.jti(), bearerClaims.subject(),
                        bearerClaims.tenantId(), bearerClaims.expiresAt()));
            }

            // Revoke the effective credential's JTI.
            revocationRepository.save(new TokenRevocation(
                    effectiveClaims.jti(), effectiveClaims.subject(),
                    effectiveClaims.tenantId(), effectiveClaims.expiresAt()));

            String sessionId = effectiveClaims.sessionId() != null
                    ? effectiveClaims.sessionId()
                    : sessionService.findCurrentSessionId(
                            effectiveClaims.jti(), effectiveClaims.tenantId()).orElse(null);
            if (sessionId != null) {
                sessionService.revokeSession(sessionId, effectiveClaims.subject(),
                        effectiveClaims.tenantId());
            } else {
                sessionService.invalidateRevocationCacheAfterCommit();
            }

            auditService.record(AuditEntry.builder(effectiveClaims.tenantId(),
                            AuditAction.LOGGED_OUT, AuditResourceType.USER)
                    .actorId(effectiveClaims.subject())
                    .resourceId(effectiveClaims.subject())
                    .sourceAddress(sourceAddress)
                    .build());

            log.info("Logout (userId={}, tenant={})",
                    effectiveClaims.subject(), effectiveClaims.tenantId());
        }

        return preserveCookie ? LogoutResult.PRESERVE_COOKIE : LogoutResult.CLEAR_COOKIE;
    }

    /**
     * Resolves which claims authorize revocation of the specified target
     * session. Returns the matching claims, or {@code null} if neither
     * credential references the target.
     * <p>Bearer is preferred when both credentials reference the target
     * (it carries the access JTI for direct revocation).
     */
    private static TokenClaims resolveAuthorizedClaimsForTarget(String targetSessionId,
                                                                 TokenClaims bearerClaims,
                                                                 TokenClaims refreshClaims) {
        if (bearerClaims != null && targetSessionId.equals(bearerClaims.sessionId())) {
            return bearerClaims;
        }
        if (refreshClaims != null && targetSessionId.equals(refreshClaims.sessionId())) {
            return refreshClaims;
        }
        return null;
    }

    /**
     * Resolves which claims are authoritative for logout when no explicit
     * target session is specified (backward-compatible path).
     * <p>Bearer takes priority — it represents the session the user is
     * actively logged into. The refresh cookie may reference a newer
     * session (e.g. after a login in another tab).
     */
    private static TokenClaims resolveLogoutClaims(TokenClaims bearerClaims,
                                                    TokenClaims refreshClaims) {
        if (bearerClaims != null) return bearerClaims;
        return refreshClaims;
    }

    /**
     * Validates the refresh token cookie without throwing. Returns null
     * when the cookie is absent, blank, expired, malformed, or not a
     * refresh token.
     */
    private TokenClaims validateRefreshToken(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) return null;
        try {
            TokenClaims claims = tokenService.validate(refreshToken);
            if (claims != null && claims.tokenType() == TokenType.REFRESH) {
                return claims;
            }
            return null;
        } catch (Exception e) {
            log.debug("Refresh cookie validation failed during logout: {}", e.getMessage());
            return null;
        }
    }
}
