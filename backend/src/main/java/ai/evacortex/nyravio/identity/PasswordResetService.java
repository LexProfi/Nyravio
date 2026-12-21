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

import ai.evacortex.nyravio.notification.NotificationService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final int TOKEN_BYTES = 32;
    private static final Duration TOKEN_TTL = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final PasswordResetRateLimitRepository rateLimitRepository;
    private final PasswordHistoryRepository passwordHistoryRepository;
    private final PasswordService passwordService;
    private final SessionService sessionService;
    private final SecurityEpochCacheService epochCache;
    private final NotificationService notificationService;
    private final IdentityProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();

    public PasswordResetService(UserRepository userRepository,
                                PasswordResetTokenRepository resetTokenRepository,
                                PasswordResetRateLimitRepository rateLimitRepository,
                                PasswordHistoryRepository passwordHistoryRepository,
                                PasswordService passwordService,
                                SessionService sessionService,
                                SecurityEpochCacheService epochCache,
                                NotificationService notificationService,
                                IdentityProperties properties) {
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.rateLimitRepository = rateLimitRepository;
        this.passwordHistoryRepository = passwordHistoryRepository;
        this.passwordService = passwordService;
        this.sessionService = sessionService;
        this.epochCache = epochCache;
        this.notificationService = notificationService;
        this.properties = properties;
    }

    @Transactional
    public void requestReset(String email, String tenantId) {
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        String emailHash = MfaService.sha256(normalizedEmail);

        if (isRateLimited(tenantId, emailHash)) {
            log.debug("Password reset rate limited (tenant={}, emailHash={})", tenantId, emailHash);
            return;
        }

        recordRateLimitAttempt(tenantId, emailHash);

        var userOpt = userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail);
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()) {
            log.debug("Password reset requested for unknown/disabled user (tenant={})", tenantId);
            return;
        }

        User user = userOpt.get();
        byte[] tokenBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(tokenBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        String tokenHash = MfaService.sha256(rawToken);

        Instant expiresAt = Instant.now().plus(TOKEN_TTL);
        resetTokenRepository.save(new PasswordResetToken(user.getId(), tenantId, tokenHash, expiresAt));

        notificationService.sendPasswordResetNotification(normalizedEmail, rawToken, tenantId);
        log.info("Password reset token issued (userId={}, tenant={})", user.getId(), tenantId);
    }

    @Transactional
    public void confirmReset(String rawToken, String newPassword, String tenantId) {
        String tokenHash = MfaService.sha256(rawToken);

        var tokenOpt = resetTokenRepository.findByTokenHash(tokenHash);
        if (tokenOpt.isEmpty()) {
            throw new InvalidResetTokenException();
        }

        PasswordResetToken resetToken = tokenOpt.get();
        if (resetToken.isUsed() || resetToken.isExpired()) {
            throw new InvalidResetTokenException();
        }

        if (!resetToken.getTenantId().equals(tenantId)) {
            throw new InvalidResetTokenException();
        }

        var userOpt = userRepository.findById(resetToken.getUserId());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled() || !tenantId.equals(userOpt.get().getTenantId())) {
            throw new InvalidResetTokenException();
        }

        User user = userOpt.get();
        checkPasswordHistory(user.getId(), newPassword);

        String newHash = passwordService.hash(newPassword);

        if (resetTokenRepository.consume(resetToken.getId(), tenantId, Instant.now()) != 1) {
            throw new InvalidResetTokenException();
        }
        passwordHistoryRepository.save(new PasswordHistory(user.getId(), user.getPasswordHash()));

        user.setPasswordHash(newHash);
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);

        sessionService.revokeAllForUser(user.getId(), tenantId);
        userRepository.incrementSecurityEpoch(user.getId());
        evictEpochCacheAfterCommit(user.getId());

        log.info("Password reset confirmed (userId={}, tenant={})", user.getId(), tenantId);
    }

    private void checkPasswordHistory(String userId, String newPassword) {
        List<PasswordHistory> recent = passwordHistoryRepository
                .findRecentByUserId(userId, PageRequest.of(0, properties.passwordHistorySize()));

        for (PasswordHistory entry : recent) {
            if (passwordService.verify(newPassword, entry.getPasswordHash())) {
                throw new PasswordPolicyException("New password must not match any of the last "
                        + properties.passwordHistorySize() + " passwords");
            }
        }
    }

    private boolean isRateLimited(String tenantId, String emailHash) {
        Instant windowStart = currentWindowStart();
        var limitOpt = rateLimitRepository
                .findByTenantIdAndEmailHashAndWindowStart(tenantId, emailHash, windowStart);

        return limitOpt.map(limit -> limit.getAttemptCount() >= properties.passwordResetRateLimitPerHour())
                .orElse(false);
    }

    private void recordRateLimitAttempt(String tenantId, String emailHash) {
        Instant windowStart = currentWindowStart();
        var limitOpt = rateLimitRepository
                .findByTenantIdAndEmailHashAndWindowStart(tenantId, emailHash, windowStart);

        if (limitOpt.isPresent()) {
            PasswordResetRateLimit limit = limitOpt.get();
            limit.setAttemptCount(limit.getAttemptCount() + 1);
            rateLimitRepository.save(limit);
        } else {
            rateLimitRepository.save(new PasswordResetRateLimit(tenantId, emailHash, windowStart));
        }
    }

    private static Instant currentWindowStart() {
        return Instant.now().truncatedTo(ChronoUnit.HOURS);
    }

    private void evictEpochCacheAfterCommit(String userId) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            epochCache.evict(userId);
                        }
                    });
        } else {
            epochCache.evict(userId);
        }
    }
}
