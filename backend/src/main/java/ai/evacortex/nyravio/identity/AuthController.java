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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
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

/**
 * Authentication endpoints: login, token refresh, and logout.
 * All authentication failures produce a generic 401 to prevent information leakage.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final ResponseEntity<LoginResponse> UNAUTHORIZED =
            ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final TokenRevocationRepository revocationRepository;
    private final AccountLockoutService lockoutService;
    private final AuditService auditService;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    public AuthController(UserRepository userRepository, PasswordService passwordService,
                          TokenService tokenService, TokenRevocationRepository revocationRepository,
                          AccountLockoutService lockoutService, AuditService auditService,
                          TenantProperties tenantProperties, TenantRepository tenantRepository) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.revocationRepository = revocationRepository;
        this.lockoutService = lockoutService;
        this.auditService = auditService;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @PostMapping("/login")
    @Transactional
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader,
            HttpServletRequest httpRequest) {

        String tenantId = resolveTenant(tenantHeader);
        String normalizedEmail = request.email().toLowerCase(java.util.Locale.ROOT);
        String sourceAddress = httpRequest.getRemoteAddr();

        var userOpt = userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail);
        if (userOpt.isEmpty()) {
            passwordService.verifyDummy(request.password());
            log.debug("Login failed: user not found (tenant={})", tenantId);
            auditLoginFailed(tenantId, null, sourceAddress, "user_not_found");
            return UNAUTHORIZED;
        }

        User user = userOpt.get();

        // Account lockout check — still verify password for timing safety
        if (lockoutService.isLocked(user)) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account locked (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_locked");
            return UNAUTHORIZED;
        }

        if (!user.isEnabled()) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account disabled (userId={})", user.getId());
            auditLoginFailed(tenantId, user.getId(), sourceAddress, "account_disabled");
            return UNAUTHORIZED;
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
            return UNAUTHORIZED;
        }

        // Successful login — reset lockout and issue tokens
        lockoutService.resetOnSuccess(user);
        user.setLastActive(Instant.now());
        userRepository.save(user);

        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole());
        LoginResponse response = new LoginResponse(
                tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name());

        auditService.record(AuditEntry.builder(tenantId, AuditAction.LOGGED_IN, AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .build());

        log.info("Login successful (userId={}, tenant={})", user.getId(), tenantId);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/refresh")
    @Transactional
    public ResponseEntity<LoginResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        TokenClaims claims = tokenService.validate(request.refreshToken());
        if (claims == null || claims.tokenType() != TokenType.REFRESH) {
            return UNAUTHORIZED;
        }

        if (revocationRepository.existsByJti(claims.jti())) {
            log.debug("Refresh rejected: token revoked (jti={})", claims.jti());
            return UNAUTHORIZED;
        }

        var userOpt = userRepository.findById(claims.subject());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()) {
            return UNAUTHORIZED;
        }

        User user = userOpt.get();

        if (!claims.tenantId().equals(user.getTenantId())) {
            log.debug("Refresh rejected: tenant mismatch (token={}, user={})",
                    claims.tenantId(), user.getTenantId());
            return UNAUTHORIZED;
        }

        // Revoke the old refresh token (rotation per spec §3.7/§3.9)
        revocationRepository.save(new TokenRevocation(
                claims.jti(), user.getId(), user.getTenantId(), claims.expiresAt()));

        TokenPair tokens = tokenService.issueTokens(user.getId(), user.getTenantId(), user.getRole());
        LoginResponse response = new LoginResponse(
                tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name());

        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    @Transactional
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        revocationRepository.save(new TokenRevocation(
                claims.jti(), claims.subject(), claims.tenantId(), claims.expiresAt()));

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.LOGGED_OUT,
                        AuditResourceType.USER)
                .actorId(claims.subject())
                .resourceId(claims.subject())
                .sourceAddress(request.getRemoteAddr())
                .build());

        log.info("Logout (userId={}, tenant={})", claims.subject(), claims.tenantId());
        return ResponseEntity.noContent().build();
    }

    private void auditLoginFailed(String tenantId, String userId, String sourceAddress, String reason) {
        auditService.record(AuditEntry.builder(tenantId, AuditAction.LOGIN_FAILED, AuditResourceType.USER)
                .actorId(userId)
                .sourceAddress(sourceAddress)
                .details("{\"reason\":\"" + reason + "\"}")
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
}
