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
import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class LoginService {
    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final AccountLockoutService lockoutService;
    private final MfaService mfaService;
    private final SessionService sessionService;
    private final TrustedDeviceService trustedDeviceService;
    private final MfaPolicyService mfaPolicyService;
    private final AuditService auditService;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;
    private final IdentityProperties identityProperties;
    private final TenantPolicyProvider tenantPolicyProvider;

    LoginService(
            UserRepository userRepository,
            PasswordService passwordService,
            TokenService tokenService,
            AccountLockoutService lockoutService,
            MfaService mfaService,
            SessionService sessionService,
            TrustedDeviceService trustedDeviceService,
            MfaPolicyService mfaPolicyService,
            AuditService auditService,
            TenantProperties tenantProperties,
            TenantRepository tenantRepository,
            IdentityProperties identityProperties,
            TenantPolicyProvider tenantPolicyProvider) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.lockoutService = lockoutService;
        this.mfaService = mfaService;
        this.sessionService = sessionService;
        this.trustedDeviceService = trustedDeviceService;
        this.mfaPolicyService = mfaPolicyService;
        this.auditService = auditService;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
        this.identityProperties = identityProperties;
        this.tenantPolicyProvider = tenantPolicyProvider;
    }

    @Transactional
    public SignInResult login(LoginRequest request, String tenantHeader, String trustedToken,
                              String userAgent, String sourceAddress) {
        String tenantId = resolveTenant(tenantHeader);
        if (tenantPolicyProvider.isSsoOnly(tenantId)) {
            return SignInResult.Rejection.SSO_REQUIRED;
        }

        String normalizedEmail = request.email().toLowerCase(Locale.ROOT);

        var userOpt = userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail);
        if (userOpt.isEmpty()) {
            passwordService.verifyDummy(request.password());
            log.debug("Login failed: user not found (tenant={})", tenantId);
            auditLoginFailed(tenantId, null, sourceAddress, "user_not_found");
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        User user = userOpt.get();

        if (lockoutService.isLocked(user)) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account locked (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_locked");
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        if (!user.isEnabled()) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account disabled (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_disabled");
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        if (!passwordService.verify(request.password(), user.getPasswordHash())) {
            boolean locked = lockoutService.recordFailedAttempt(user);
            userRepository.save(user);
            log.debug("Login failed: wrong credentials (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "wrong_credentials");
            if (locked) {
                auditUser(user, sourceAddress, AuditAction.ACCOUNT_LOCKED);
            }
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        lockoutService.resetOnSuccess(user);
        user.setLastActive(Instant.now());
        userRepository.save(user);

        if (user.isMfaEnabled()) {
            if (trustedToken != null && !trustedToken.isBlank()
                    && trustedDeviceService.verifyTrustedDevice(trustedToken, user.getId(), tenantId)) {
                log.info("MFA bypassed via trusted device (userId={}, tenant={})", user.getId(), tenantId);
            } else {
                String pendingToken = tokenService.issuePendingMfaToken(
                        user.getId(), tenantId, user.getRole());
                log.info("MFA challenge issued (userId={}, tenant={})", user.getId(), tenantId);
                return new SignInResult.Challenge(pendingToken, identityProperties.pendingMfaTokenSeconds());
            }
        } else if (mfaPolicyService.isMfaRequired(tenantId)) {
            throw new MfaEnrollmentRequiredException();
        }

        return establishSession(user, userAgent, sourceAddress, false, null);
    }

    @Transactional
    public SignInResult verifyMfa(MfaLoginRequest request, String userAgent, String sourceAddress) {
        TokenClaims claims = tokenService.validate(request.mfaPendingToken());
        if (claims == null || claims.tokenType() != TokenType.PENDING_MFA) {
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        var userOpt = userRepository.findById(claims.subject());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled() || !userOpt.get().isMfaEnabled()) {
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        User user = userOpt.get();
        if (!claims.tenantId().equals(user.getTenantId())) {
            return SignInResult.Rejection.INVALID_CREDENTIALS;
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
            auditUser(user, sourceAddress, AuditAction.MFA_VERIFY_FAILED);
            if (locked) {
                auditUser(user, sourceAddress, AuditAction.ACCOUNT_LOCKED);
            }
            log.debug("MFA verification failed (userId={})", user.getId());
            return SignInResult.Rejection.INVALID_CREDENTIALS;
        }

        lockoutService.resetOnSuccess(user);
        user.setLastActive(Instant.now());
        userRepository.save(user);

        return establishSession(user, userAgent, sourceAddress, request.shouldTrustDevice(),
                isRecovery ? AuditAction.RECOVERY_CODE_USED : AuditAction.MFA_VERIFY_SUCCESS);
    }

    private SignInResult establishSession(User user, String userAgent, String sourceAddress,
                                          boolean trustDevice, AuditAction mfaAction) {
        String tenantId = user.getTenantId();
        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole(),
                user.getSecurityEpoch(), sessionId);
        sessionService.createSession(sessionId, user.getId(), tenantId, tokens.refreshJti(),
                tokens.accessJti(), userAgent, sourceAddress, tokens.refreshExpiresAt());

        String trustedDeviceToken = null;
        if (trustDevice) {
            trustedDeviceToken = trustedDeviceService.createTrustedDevice(
                    user.getId(), tenantId, null, userAgent, sourceAddress);
            auditUser(user, sourceAddress, AuditAction.DEVICE_TRUSTED);
        }
        if (mfaAction != null) {
            auditUser(user, sourceAddress, mfaAction);
        }
        auditUser(user, sourceAddress, AuditAction.LOGGED_IN);
        log.info("Login successful (userId={}, tenant={}, mfa={})", user.getId(), tenantId, mfaAction);
        return new SignInResult.Granted(tokens, sessionId, user, trustedDeviceToken);
    }

    private void auditUser(User user, String sourceAddress, AuditAction action) {
        auditService.record(AuditEntry.builder(user.getTenantId(), action, AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());
    }

    private void auditLoginFailed(String tenantId, String userId, String sourceAddress, String reason) {
        auditService.record(AuditEntry.builder(tenantId, AuditAction.LOGIN_FAILED, AuditResourceType.USER)
                .actorId(userId)
                .sourceAddress(sourceAddress)
                .details("{\"reason\":\"" + escapeJson(reason) + "\"}")
                .build());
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
