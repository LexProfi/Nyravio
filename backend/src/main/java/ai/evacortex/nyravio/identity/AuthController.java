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

import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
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

/** Authentication endpoints: login and token refresh. All failures produce a generic 401. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final TokenRevocationRepository revocationRepository;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    public AuthController(UserRepository userRepository, PasswordService passwordService,
                          TokenService tokenService, TokenRevocationRepository revocationRepository,
                          TenantProperties tenantProperties, TenantRepository tenantRepository) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.revocationRepository = revocationRepository;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @PostMapping("/login")
    @Transactional
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader) {

        String tenantId = resolveTenant(tenantHeader);

        String normalizedEmail = request.email().toLowerCase(java.util.Locale.ROOT);
        var userOpt = userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail);
        if (userOpt.isEmpty()) {
            passwordService.verifyDummy(request.password());
            log.debug("Login failed: user not found (tenant={})", tenantId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userOpt.get();

        if (!user.isEnabled()) {
            passwordService.verify(request.password(), user.getPasswordHash());
            log.debug("Login failed: account disabled (userId={})", user.getId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (!passwordService.verify(request.password(), user.getPasswordHash())) {
            log.debug("Login failed: wrong credentials (userId={})", user.getId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        user.setLastActive(Instant.now());
        userRepository.save(user);

        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole());
        LoginResponse response = new LoginResponse(
                tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name());

        log.info("Login successful (userId={}, tenant={})", user.getId(), tenantId);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/refresh")
    @Transactional(readOnly = true)
    public ResponseEntity<LoginResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        TokenClaims claims = tokenService.validate(request.refreshToken());
        if (claims == null || claims.tokenType() != TokenType.REFRESH) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (revocationRepository.existsByJti(claims.jti())) {
            log.debug("Refresh rejected: token revoked (jti={})", claims.jti());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        var userOpt = userRepository.findById(claims.subject());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userOpt.get();

        if (!claims.tenantId().equals(user.getTenantId())) {
            log.debug("Refresh rejected: tenant mismatch (token={}, user={})",
                    claims.tenantId(), user.getTenantId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        TokenPair tokens = tokenService.issueTokens(user.getId(), user.getTenantId(), user.getRole());
        LoginResponse response = new LoginResponse(
                tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name());

        return ResponseEntity.ok(response);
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
