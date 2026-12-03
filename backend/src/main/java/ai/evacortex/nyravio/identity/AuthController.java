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
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final TokenRevocationRepository revocationRepository;
    private final AccountLockoutService lockoutService;
    private final MfaService mfaService;
    private final SessionService sessionService;
    private final TrustedDeviceService trustedDeviceService;
    private final MfaPolicyService mfaPolicyService;
    private final AuditService auditService;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;
    private final IdentityProperties identityProperties;
    private final AdminConfigRepository adminConfigRepository;
    private final AuthRateLimiter authRateLimiter;
    private final CsrfTokenService csrfTokenService;
    private final AuthCookieService authCookieService;

    public AuthController(UserRepository userRepository, PasswordService passwordService,
                          TokenService tokenService, TokenRevocationRepository revocationRepository,
                          AccountLockoutService lockoutService, MfaService mfaService,
                          SessionService sessionService, TrustedDeviceService trustedDeviceService,
                          MfaPolicyService mfaPolicyService, AuditService auditService,
                          TenantProperties tenantProperties, TenantRepository tenantRepository,
                          IdentityProperties identityProperties,
                          AdminConfigRepository adminConfigRepository,
                          AuthRateLimiter authRateLimiter,
                          CsrfTokenService csrfTokenService,
                          AuthCookieService authCookieService) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.revocationRepository = revocationRepository;
        this.lockoutService = lockoutService;
        this.mfaService = mfaService;
        this.sessionService = sessionService;
        this.trustedDeviceService = trustedDeviceService;
        this.mfaPolicyService = mfaPolicyService;
        this.auditService = auditService;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
        this.identityProperties = identityProperties;
        this.adminConfigRepository = adminConfigRepository;
        this.authRateLimiter = authRateLimiter;
        this.csrfTokenService = csrfTokenService;
        this.authCookieService = authCookieService;
    }

    private static final String SSO_ONLY_KEY = "identity.federation.sso-only";

    @PostMapping("/login")
    @Transactional
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        authRateLimiter.checkRate(httpRequest.getRemoteAddr());

        String tenantId = resolveTenant(tenantHeader);

        if (isSsoOnly(tenantId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Local login is disabled — use SSO to authenticate",
                                 "ssoEndpoint", "/api/auth/sso/providers"));
        }

        String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
        String sourceAddress = httpRequest.getRemoteAddr();

        var userOpt = userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail);
        if (userOpt.isEmpty()) {
            passwordService.verifyDummy(request.password());
            log.debug("Login failed: user not found (tenant={})", tenantId);
            auditLoginFailed(tenantId, null, sourceAddress, "user_not_found");
            return unauthorized();
        }

        User user = userOpt.get();

        if (lockoutService.isLocked(user)) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account locked (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_locked");
            return unauthorized();
        }

        if (!user.isEnabled()) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account disabled (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_disabled");
            return unauthorized();
        }

        if (!passwordService.verify(request.password(), user.getPasswordHash())) {
            boolean locked = lockoutService.recordFailedAttempt(user);
            userRepository.save(user);
            log.debug("Login failed: wrong credentials (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "wrong_credentials");
            if (locked) {
                auditService.record(AuditEntry.builder(tenantId, AuditAction.ACCOUNT_LOCKED,
                                AuditResourceType.USER)
                        .actorId(user.getId())
                        .resourceId(user.getId())
                        .sourceAddress(sourceAddress)
                        .build());
            }
            return unauthorized();
        }

        lockoutService.resetOnSuccess(user);
        user.setLastActive(Instant.now());
        userRepository.save(user);

        if (user.isMfaEnabled()) {
            String trustedToken = authCookieService.getTrustedDeviceToken(httpRequest);
            if (trustedToken != null && !trustedToken.isBlank()
                    && trustedDeviceService.verifyTrustedDevice(trustedToken, user.getId(), tenantId)) {
                log.info("MFA bypassed via trusted device (userId={}, tenant={})", user.getId(), tenantId);
            } else {
                String pendingToken = tokenService.issuePendingMfaToken(
                        user.getId(), tenantId, user.getRole());
                log.info("MFA challenge issued (userId={}, tenant={})", user.getId(), tenantId);
                return ResponseEntity.ok(new MfaChallengeResponse(
                        true, pendingToken, identityProperties.pendingMfaTokenSeconds()));
            }
        } else if (mfaPolicyService.isMfaRequired(tenantId)) {
            throw new MfaEnrollmentRequiredException();
        }

        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole(), user.getSecurityEpoch(), sessionId);
        sessionService.createSession(sessionId, user.getId(), tenantId, tokens.refreshJti(), tokens.accessJti(),
                httpRequest.getHeader("User-Agent"), sourceAddress, tokens.refreshExpiresAt());

        authCookieService.setRefreshTokenCookie(httpResponse, tokens.refreshToken());

        LoginResponse response = new LoginResponse(
                tokens.accessToken(), null, tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name(),
                avatarUrl(user), null, csrfTokenService.generate(sessionId));

        auditService.record(AuditEntry.builder(tenantId, AuditAction.LOGGED_IN, AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());

        log.info("Login successful (userId={}, tenant={})", user.getId(), tenantId);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/mfa/verify")
    @Transactional
    public ResponseEntity<?> verifyMfa(
            @Valid @RequestBody MfaLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        String sourceAddress = httpRequest.getRemoteAddr();
        authRateLimiter.checkRate(sourceAddress);

        TokenClaims claims = tokenService.validate(request.mfaPendingToken());
        if (claims == null || claims.tokenType() != TokenType.PENDING_MFA) {
            return unauthorized();
        }

        var userOpt = userRepository.findById(claims.subject());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled() || !userOpt.get().isMfaEnabled()) {
            return unauthorized();
        }

        User user = userOpt.get();
        if (!claims.tenantId().equals(user.getTenantId())) {
            return unauthorized();
        }
        boolean verified = false;
        boolean isRecovery = false;

        if (request.totpCode() != null && !request.totpCode().isBlank()) {
            verified = mfaService.verifyTotp(user, request.totpCode());
        } else if (request.recoveryCode() != null && !request.recoveryCode().isBlank()) {
            verified = mfaService.verifyRecoveryCode(user, request.recoveryCode());
            isRecovery = true;
        }

        if (!verified) {
            boolean locked = lockoutService.recordFailedAttempt(user);
            userRepository.save(user);
            auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.MFA_VERIFY_FAILED,
                            AuditResourceType.USER)
                    .actorId(user.getId())
                    .resourceId(user.getId())
                    .sourceAddress(sourceAddress)
                    .build());
            if (locked) {
                auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.ACCOUNT_LOCKED,
                                AuditResourceType.USER)
                        .actorId(user.getId())
                        .resourceId(user.getId())
                        .sourceAddress(sourceAddress)
                        .build());
            }
            log.debug("MFA verification failed (userId={})", user.getId());
            return unauthorized();
        }

        lockoutService.resetOnSuccess(user);
        user.setLastActive(Instant.now());
        userRepository.save(user);

        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), claims.tenantId(), user.getRole(), user.getSecurityEpoch(), sessionId);
        String userAgent = httpRequest.getHeader("User-Agent");
        sessionService.createSession(sessionId, user.getId(), claims.tenantId(), tokens.refreshJti(), tokens.accessJti(),
                userAgent, sourceAddress, tokens.refreshExpiresAt());

        authCookieService.setRefreshTokenCookie(httpResponse, tokens.refreshToken());

        if (request.shouldTrustDevice()) {
            String trustedDeviceToken = trustedDeviceService.createTrustedDevice(
                    user.getId(), claims.tenantId(), null, userAgent, sourceAddress);
            authCookieService.setTrustedDeviceCookie(httpResponse, trustedDeviceToken);
            auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DEVICE_TRUSTED,
                            AuditResourceType.USER)
                    .actorId(user.getId())
                    .resourceId(user.getId())
                    .sourceAddress(sourceAddress)
                    .build());
        }

        LoginResponse response = new LoginResponse(
                tokens.accessToken(), null, tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name(),
                avatarUrl(user), null, csrfTokenService.generate(sessionId));

        auditService.record(AuditEntry.builder(claims.tenantId(),
                        isRecovery ? AuditAction.RECOVERY_CODE_USED : AuditAction.MFA_VERIFY_SUCCESS,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());
        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.LOGGED_IN,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());

        log.info("MFA login successful (userId={}, recovery={})", user.getId(), isRecovery);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/refresh")
    @Transactional
    public ResponseEntity<?> refresh(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        // Origin validation and CSRF (X-Requested-With) are enforced by
        // CsrfValidationFilter for cookie-authenticated requests.
        String refreshToken = authCookieService.getRefreshToken(httpRequest);
        if (refreshToken == null || refreshToken.isBlank()) {
            return unauthorized();
        }
        TokenClaims claims = tokenService.validate(refreshToken);
        if (claims == null || claims.tokenType() != TokenType.REFRESH) {
            return unauthorized();
        }

        if (revocationRepository.existsByJti(claims.jti())) {
            log.debug("Refresh rejected: token revoked (jti={})", claims.jti());
            return unauthorized();
        }

        // AUD-R12-01: Session identity guard — prevent cross-session rotation
        // when the browser's cookie changed between tabs. The header is optional;
        // omitting it preserves backward compatibility (initialization, legacy clients).
        String expectedSession = httpRequest.getHeader("X-Expected-Session");
        if (expectedSession != null && !expectedSession.isBlank()
                && !expectedSession.equals(claims.sessionId())) {
            log.debug("Refresh rejected: session identity mismatch (expected={}, cookie={})",
                    expectedSession, claims.sessionId());
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }

        // Generate JTIs upfront so rotation can record them before token issuance.
        String newAccessJti = UUID.randomUUID().toString();
        String newRefreshJti = UUID.randomUUID().toString();

        // Compute the new session expiry from the same base instant that
        // token issuance will use later (AUTH-03 alignment).  The token's
        // actual `exp` claim is derived from Instant.now() inside issueTokens
        // — the session expiry must match the refresh token lifetime.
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
            return unauthorized();
        }

        // Re-read user AFTER rotation to close the TOCTOU window.
        // The session lock is held in this transaction so the user state
        // we read here is consistent with the rotation outcome.
        // Throw instead of returning 401 so the transaction rolls back,
        // preventing orphaned rotated credentials (AUTH-03).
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

        authCookieService.setRefreshTokenCookie(httpResponse, tokens.refreshToken());

        LoginResponse response = new LoginResponse(
                tokens.accessToken(), null, tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name(),
                avatarUrl(user), null, csrfTokenService.generate(sessionIdOpt.get()));

        return ResponseEntity.ok(response);
    }

    @org.springframework.web.bind.annotation.GetMapping("/csrf")
    public ResponseEntity<java.util.Map<String, String>> csrfToken(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null || claims.sessionId() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String token = csrfTokenService.generate(claims.sessionId());
        return ResponseEntity.ok(java.util.Map.of("csrfToken", token));
    }

    @PostMapping("/logout")
    @Transactional
    public ResponseEntity<Void> logout(@RequestBody(required = false) LogoutRequest body,
                                       HttpServletRequest request, HttpServletResponse httpResponse) {
        TokenClaims bearerClaims = (TokenClaims) request.getAttribute("tokenClaims");
        TokenClaims refreshClaims = safeValidateRefreshCookie(request);

        String targetSessionId = (body != null && body.sessionId() != null
                && !body.sessionId().isBlank()) ? body.sessionId() : null;

        // Determine the effective claims for this logout operation.
        // Session ID is a non-secret identifier, not a credential — knowing
        // it alone does not authorize revocation.
        TokenClaims effectiveClaims;
        if (targetSessionId != null) {
            // Explicit target: at least one credential must reference this
            // specific session. Reject when credentials are absent or
            // reference a different session — never revoke the wrong session
            // and never revoke without authorization.
            effectiveClaims = resolveAuthorizedClaimsForTarget(
                    targetSessionId, bearerClaims, refreshClaims);
            if (effectiveClaims == null) {
                log.debug("Logout denied: no credential authorizes target session (target={})",
                        targetSessionId);
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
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
            // — which is not the logout target (AUD-R9-01).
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
                    .sourceAddress(request.getRemoteAddr())
                    .build());

            log.info("Logout (userId={}, tenant={})",
                    effectiveClaims.subject(), effectiveClaims.tenantId());
        }

        // Clear session cookies only when they belong to the revoked session.
        if (!preserveCookie) {
            authCookieService.clearSessionCookies(httpResponse);
        }
        return ResponseEntity.noContent().build();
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
    private TokenClaims safeValidateRefreshCookie(HttpServletRequest request) {
        String refreshToken = authCookieService.getRefreshToken(request);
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

    private static <T> ResponseEntity<T> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    private static String avatarUrl(User user) {
        return user.getAvatarFileId() != null
                ? "/api/files/" + user.getAvatarFileId() + "/content"
                : null;
    }

    private void auditLoginFailed(String tenantId, String userId, String sourceAddress, String reason) {
        auditService.record(AuditEntry.builder(tenantId, AuditAction.LOGIN_FAILED, AuditResourceType.USER)
                .actorId(userId)
                .sourceAddress(sourceAddress)
                .details("{\"reason\":\"" + escapeJson(reason) + "\"}")
                .build());
    }

    private boolean isSsoOnly(String tenantId) {
        return adminConfigRepository.findByTenantIdAndConfigKey(tenantId, SSO_ONLY_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(false);
    }

    private String resolveTenant(String tenantHeader) {
        if (tenantProperties.singleTenant()) {
            return tenantProperties.defaultId();
        }
        if (tenantHeader == null || tenantHeader.isBlank()) {
            throw new TenantResolutionException("Missing X-Tenant-Id header");
        }
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(tenantHeader).matches()) {
            throw new TenantResolutionException("Invalid X-Tenant-Id format");
        }
        tenantRepository.findByIdAndStatus(tenantHeader, TenantStatus.ACTIVE)
                .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active"));
        return tenantHeader;
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
