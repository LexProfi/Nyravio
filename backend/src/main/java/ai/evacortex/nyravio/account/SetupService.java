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
package ai.evacortex.nyravio.account;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TenantPolicyProvider;
import ai.evacortex.nyravio.identity.TokenPair;
import ai.evacortex.nyravio.identity.TokenService;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.startup.NetworkAllowlistChecker;
import ai.evacortex.nyravio.startup.SetupProperties;
import ai.evacortex.nyravio.tenant.TenantProperties;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "true", matchIfMissing = true)
class SetupService {
    sealed interface Result permits Created, Rejection {}
    enum Rejection implements Result { FORBIDDEN, COMPLETED, CONCURRENT }
    record Created(TokenPair tokens, String sessionId, String userId, String displayName, Role role) implements Result {
        @Override public String toString() { return "Created"; }
    }

    private static final Logger log = LoggerFactory.getLogger(SetupService.class);
    private final TransactionTemplate registration;
    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final SessionService sessionService;
    private final String tenantId;
    private final TenantPolicyProvider tenantPolicyProvider;
    private final NetworkAllowlistChecker networkAllowlistChecker;
    private final String setupToken;

    SetupService(PlatformTransactionManager manager, UserRepository userRepository, PasswordService passwordService,
                 TokenService tokenService, SessionService sessionService, TenantProperties tenantProperties,
                 TenantPolicyProvider tenantPolicyProvider, SetupProperties setupProperties) {
        this.registration = new TransactionTemplate(manager);
        registration.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        this.userRepository = userRepository;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.sessionService = sessionService;
        this.tenantId = tenantProperties.defaultId();
        this.tenantPolicyProvider = tenantPolicyProvider;
        this.networkAllowlistChecker = new NetworkAllowlistChecker(setupProperties.networkAllowlist());
        this.setupToken = setupProperties.token();
    }

    boolean required() {
        return !tenantPolicyProvider.isSetupCompleted(tenantId);
    }

    Result register(SetupRequest request, String presentedToken, String userAgent, String address) {
        if (!isSetupAccessAllowed(presentedToken, address)) {
            log.warn("Setup access denied for remote address {}", address);
            return Rejection.FORBIDDEN;
        }
        // PostgreSQL may reject the losing transaction at commit, after the callback returns.
        try {
            Result result = registration.execute(status -> createAdmin(request, userAgent, address));
            if (result instanceof Created created) {
                log.info("First user created via setup (userId={}, tenant={})", created.userId(), tenantId);
            }
            return result;
        } catch (RuntimeException failure) {
            if (!isSetupConflict(failure)) throw failure;
            log.warn("Concurrent setup rejected for tenant {}", tenantId);
            return Rejection.CONCURRENT;
        }
    }

    private static boolean isSetupConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "40001".equals(sql.getSQLState())) return true;
            if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                    && ("admin_config_pkey".equals(violation.getConstraintName())
                    || "uq_users_tenant_email".equals(violation.getConstraintName()))) return true;
        }
        return false;
    }

    private boolean isSetupAccessAllowed(String presentedToken, String address) {
        // When a setup token is configured it is the ONLY accepted credential.
        // Network allowlist alone must not substitute for a mandatory token —
        // otherwise a misconfigured reverse-proxy or shared Docker network
        // silently bypasses the token requirement.
        if (setupToken != null && !setupToken.isBlank()) {
            return presentedToken != null
                    && java.security.MessageDigest.isEqual(
                            setupToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            presentedToken.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        // No token configured — fall back to network allowlist.
        return networkAllowlistChecker.isAllowed(address);
    }

    private Result createAdmin(SetupRequest request, String userAgent, String address) {
        if (tenantPolicyProvider.isSetupCompleted(tenantId)) {
            log.warn("Setup rejected: setup already completed for tenant {}", tenantId);
            return Rejection.COMPLETED;
        }

        if (userRepository.existsByTenantId(tenantId)) {
            log.warn("Setup rejected: users already exist for tenant {}", tenantId);
            return Rejection.COMPLETED;
        }

        String normalizedEmail = request.email().toLowerCase(Locale.ROOT);
        String passwordHash = passwordService.hash(request.password());
        User user = new User(tenantId, normalizedEmail, request.displayName().strip(),
                passwordHash, Role.SYSTEM_ADMIN);
        userRepository.save(user);

        Instant now = Instant.now();
        tenantPolicyProvider.markSetupCompleted(tenantId, now);

        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), tenantId, user.getRole(),
                user.getSecurityEpoch(), sessionId);
        sessionService.createSession(sessionId, user.getId(), tenantId,
                tokens.refreshJti(), tokens.accessJti(),
                userAgent, address,
                tokens.refreshExpiresAt());

        return new Created(tokens, sessionId, user.getId(), user.getDisplayName(), user.getRole());
    }
}
