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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.startup.NetworkAllowlistChecker;
import ai.evacortex.nyravio.startup.SetupProperties;
import ai.evacortex.nyravio.tenant.TenantProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/setup")
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "true", matchIfMissing = true)
public class SetupController {

    private static final Logger log = LoggerFactory.getLogger(SetupController.class);
    private static final String SETUP_COMPLETED_KEY = "setup.completed";

    private static final String SETUP_TOKEN_HEADER = "X-Setup-Token";

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final SessionService sessionService;
    private final CsrfTokenService csrfTokenService;
    private final TenantProperties tenantProperties;
    private final AdminConfigRepository adminConfigRepository;
    private final AuthCookieService authCookieService;
    private final NetworkAllowlistChecker networkAllowlistChecker;
    private final String setupToken;

    public SetupController(UserRepository userRepository, PasswordService passwordService,
                           TokenService tokenService, SessionService sessionService,
                           CsrfTokenService csrfTokenService,
                           TenantProperties tenantProperties,
                           AdminConfigRepository adminConfigRepository,
                           AuthCookieService authCookieService,
                           SetupProperties setupProperties) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.sessionService = sessionService;
        this.csrfTokenService = csrfTokenService;
        this.tenantProperties = tenantProperties;
        this.adminConfigRepository = adminConfigRepository;
        this.authCookieService = authCookieService;
        this.networkAllowlistChecker = new NetworkAllowlistChecker(setupProperties.networkAllowlist());
        this.setupToken = setupProperties.token();
    }

    @GetMapping("/status")
    public ResponseEntity<?> status() {
        if (!tenantProperties.singleTenant()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        String tenantId = tenantProperties.defaultId();
        boolean completed = adminConfigRepository
                .findByTenantIdAndConfigKey(tenantId, SETUP_COMPLETED_KEY).isPresent();
        return ResponseEntity.ok(Map.of("setupRequired", !completed));
    }

    @PostMapping
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public ResponseEntity<?> setup(@Valid @RequestBody SetupRequest request,
                                   HttpServletRequest httpRequest,
                                   HttpServletResponse httpResponse) {
        if (!tenantProperties.singleTenant()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        if (!isSetupAccessAllowed(httpRequest)) {
            log.warn("Setup rejected: remote address {} not in network allowlist "
                            + "and no valid setup token provided",
                    httpRequest.getRemoteAddr());
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "status", 403,
                    "error", "Forbidden",
                    "message", "Setup wizard access is restricted to trusted network addresses. "
                            + "Configure nyravio.setup.network-allowlist to add permitted addresses, "
                            + "or set NYRAVIO_SETUP_TOKEN and send it as the X-Setup-Token header."));
        }

        String tenantId = tenantProperties.defaultId();

        try {
            return doSetup(request, tenantId, httpRequest, httpResponse);
        } catch (TransactionSystemException | DataIntegrityViolationException e) {
            log.warn("Concurrent setup race detected for tenant {}", tenantId);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "status", 409,
                    "error", "Conflict",
                    "message", "Setup has already been completed."));
        }
    }

    private boolean isSetupAccessAllowed(HttpServletRequest httpRequest) {
        // When a setup token is configured it is the ONLY accepted credential.
        // Network allowlist alone must not substitute for a mandatory token —
        // otherwise a misconfigured reverse-proxy or shared Docker network
        // silently bypasses the token requirement.
        if (setupToken != null && !setupToken.isBlank()) {
            String presentedToken = httpRequest.getHeader(SETUP_TOKEN_HEADER);
            return presentedToken != null
                    && java.security.MessageDigest.isEqual(
                            setupToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            presentedToken.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        // No token configured — fall back to network allowlist.
        return networkAllowlistChecker.isAllowed(httpRequest.getRemoteAddr());
    }

    private ResponseEntity<?> doSetup(SetupRequest request, String tenantId,
                                      HttpServletRequest httpRequest,
                                      HttpServletResponse httpResponse) {
        if (adminConfigRepository.findByTenantIdAndConfigKey(tenantId, SETUP_COMPLETED_KEY).isPresent()) {
            log.warn("Setup rejected: setup already completed for tenant {}", tenantId);
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }

        if (userRepository.existsByTenantId(tenantId)) {
            log.warn("Setup rejected: users already exist for tenant {}", tenantId);
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }

        String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
        String passwordHash = passwordService.hash(request.password());
        User user = new User(tenantId, normalizedEmail, request.displayName().strip(),
                passwordHash, Role.SYSTEM_ADMIN);
        userRepository.save(user);

        Instant now = Instant.now();
        AdminConfigEntry completedFlag = new AdminConfigEntry(tenantId, SETUP_COMPLETED_KEY);
        completedFlag.setConfigValue("{\"completedAt\":\"" + now + "\"}");
        completedFlag.setUpdatedBy("setup-wizard");
        completedFlag.setUpdatedAt(now);
        adminConfigRepository.save(completedFlag);

        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole(),
                user.getSecurityEpoch(), sessionId);
        sessionService.createSession(sessionId, user.getId(), tenantId,
                tokens.refreshJti(), tokens.accessJti(),
                httpRequest.getHeader("User-Agent"), httpRequest.getRemoteAddr(),
                tokens.refreshExpiresAt());

        authCookieService.setRefreshTokenCookie(httpResponse, tokens.refreshToken());

        LoginResponse response = new LoginResponse(
                tokens.accessToken(), null, tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name(),
                null, null, csrfTokenService.generate(sessionId));

        log.info("First user created via setup (userId={}, tenant={})", user.getId(), tenantId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

}
