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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.account.ChangePasswordRequest;
import ai.evacortex.nyravio.account.DeleteAccountRequest;
import ai.evacortex.nyravio.account.ProfileController;
import ai.evacortex.nyravio.account.UpdateProfileRequest;
import ai.evacortex.nyravio.event.EventLogRepository;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

class AccountPostgresTest extends PostgresIntegrationTestBase {
    private static final String TENANT = "test-tenant";
    private static final String PASSWORD = "initial-password1";
    private static final String REPLACEMENT = "replacement-password2";

    @Autowired JdbcTemplate jdbc;
    @Autowired ProfileController profile;
    @Autowired EventPublisher events;
    @Autowired EventLogRepository eventLog;
    @Autowired FileStorageService storage;
    @Autowired FileUploadRepository files;
    @Autowired ApiKeyController apiKeys;
    @Autowired TrustedDeviceController devices;
    @Autowired TrustedDeviceService trusted;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PasswordService passwords;
    @Autowired PasswordResetService resets;
    @Autowired PasswordResetRateLimitRepository limits;
    @Autowired PasswordResetTokenRepository resetTokens;
    @Autowired SessionService sessions;
    @Autowired SessionRepository sessionRows;
    @Autowired SecurityEpochCacheService epochs;
    @Autowired TransactionTemplate transactions;

    private User user;
    private final String sessionId = UUID.randomUUID().toString();
    private final String token = UUID.randomUUID().toString();

    @BeforeEach
    void createAccount() {
        TenantContext.set(TENANT);
        if (!tenants.existsById(TENANT)) tenants.save(new Tenant(TENANT, "Account"));
        user = users.save(new User(TENANT, UUID.randomUUID() + "@test.local", "Account",
                passwords.hash(PASSWORD), Role.USER));
        sessions.createSession(sessionId, user.getId(), TENANT, UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), "browser", "192.0.2.1", Instant.now().plusSeconds(600));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private User stored() {
        return users.findById(user.getId()).orElseThrow();
    }

    private List<String> activeTokens() {
        return jdbc.queryForList("""
                select id from password_reset_tokens
                where tenant_id = ? and user_id = ? and used_at is null and expires_at >= current_timestamp
                """, String.class, TENANT, user.getId());
    }

    private PasswordResetToken seedToken(User owner, String raw) {
        return resetTokens.save(new PasswordResetToken(owner.getId(), owner.getTenantId(),
                MfaService.sha256(raw), Instant.now().plusSeconds(300)));
    }

    @Test
    void onlyCommittedIssuanceSupersedesThePreviousToken() {
        var previous = seedToken(user, token);
        transactions.executeWithoutResult(status -> {
            resets.requestReset(user.getEmail(), TENANT);
            resetTokens.flush();
            status.setRollbackOnly();
        });
        assertThat(activeTokens()).containsExactly(previous.getId());

        resets.requestReset(user.getEmail(), TENANT);
        var first = activeTokens();
        assertThat(first).hasSize(1).doesNotContain(previous.getId());
        resets.requestReset(user.getEmail(), TENANT);
        assertThat(activeTokens()).hasSize(1).doesNotContainAnyElementsOf(first);
        assertThatThrownBy(() -> resets.confirmReset(token, REPLACEMENT, TENANT))
                .isInstanceOf(InvalidResetTokenException.class);
        assertThat(sessionRows.existsById(sessionId)).isTrue();
    }

    @Test
    void rateWindowAdmitsOnlyTheConfiguredNumberOfAttempts() {
        var window = Instant.parse("2026-01-01T00:00:00Z");
        var hash = MfaService.sha256(user.getEmail());
        transactions.executeWithoutResult(status -> {
            for (int attempt = 1; attempt <= 4; attempt++) {
                var slot = new PasswordResetRateLimit(TENANT, hash, window);
                assertThat(limits.recordAttempt(slot, 3)).isEqualTo(attempt <= 3 ? 1 : 0);
            }
            assertThat(limits.recordAttempt(new PasswordResetRateLimit(TENANT, hash, window.plusSeconds(3600)), 3))
                    .isOne();
        });
    }

    @Test
    void simultaneousFirstRequestsLeaveOneUsableToken() throws Exception {
        var barrier = new CyclicBarrier(2);
        Callable<Void> issue = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            issueForAccount();
            return null;
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(issue);
            var second = pool.submit(issue);
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertThat(activeTokens()).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from password_reset_tokens where user_id = ?",
                Long.class, user.getId())).isEqualTo(2L);
    }

    private void issueForAccount() {
        TenantContext.set(TENANT);
        try {
            resets.requestReset(user.getEmail(), TENANT);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void replacementInvalidatesAnAlreadyLoadedTokenInAnotherTransaction() {
        var previous = seedToken(user, token);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                var loaded = resetTokens.findById(previous.getId()).orElseThrow();
                assertThat(loaded.isUsed()).isFalse();
                try {
                    pool.submit(this::issueForAccount).get(20, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                resets.confirmReset(token, REPLACEMENT, TENANT);
            })).isInstanceOf(InvalidResetTokenException.class);
        }
        assertThat(activeTokens()).hasSize(1).doesNotContain(previous.getId());
        assertThat(stored().getPasswordHash()).isEqualTo(user.getPasswordHash());
    }

    @Test
    void confirmationRetiresOnlyTheOwnersRemainingTokens() {
        String otherTenant = UUID.randomUUID().toString();
        tenants.save(new Tenant(otherTenant, "Other"));
        var peer = users.save(new User(TENANT, UUID.randomUUID() + "@test.local", "Peer",
                user.getPasswordHash(), Role.USER));
        var foreign = users.save(new User(otherTenant, user.getEmail(), "Other", user.getPasswordHash(), Role.USER));
        var peerToken = seedToken(peer, UUID.randomUUID().toString());
        var foreignToken = seedToken(foreign, UUID.randomUUID().toString());
        resets.requestReset(user.getEmail(), TENANT);
        seedToken(user, token);
        assertThat(activeTokens()).hasSize(2);
        resets.confirmReset(token, REPLACEMENT, TENANT);
        assertThat(activeTokens()).isEmpty();
        for (var other : List.of(peerToken, foreignToken)) {
            assertThat(resetTokens.findById(other.getId()).orElseThrow().isUsed()).isFalse();
        }
    }

    @Test
    void rollbackRestoresResetTokenPasswordAndSessionWithoutEvictingEpoch() {
        var sibling = seedToken(user, UUID.randomUUID().toString());
        var reset = seedToken(user, token);
        long generation = epochs.evictionGeneration();
        transactions.executeWithoutResult(status -> {
            resets.confirmReset(token, REPLACEMENT, TENANT);
            assertThat(sessionRows.existsById(sessionId)).isFalse();
            status.setRollbackOnly();
        });
        assertThat(resetTokens.findById(reset.getId()).orElseThrow().isUsed()).isFalse();
        assertThat(activeTokens()).containsExactlyInAnyOrder(reset.getId(), sibling.getId());
        assertThat(stored().getPasswordHash()).isEqualTo(user.getPasswordHash());
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch());
        assertThat(sessionRows.existsById(sessionId)).isTrue();
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        resets.confirmReset(token, REPLACEMENT, TENANT);
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(resetTokens.findById(reset.getId()).orElseThrow().isUsed()).isTrue();
        assertThat(resetTokens.findById(sibling.getId()).orElseThrow().isUsed()).isTrue();
        assertThat(activeTokens()).isEmpty();
        assertThat(passwords.verify(REPLACEMENT, stored().getPasswordHash())).isTrue();
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    @Test
    void concurrentConfirmationsConsumeOneResetTokenOnce() throws Exception {
        verifyConcurrentConfirmations(token, token);
    }

    @Test
    void concurrentConfirmationsOfDifferentOutstandingTokensCannotBothSucceed() throws Exception {
        verifyConcurrentConfirmations(token, UUID.randomUUID().toString());
    }

    private void verifyConcurrentConfirmations(String firstRaw, String secondRaw) throws Exception {
        var firstToken = seedToken(user, firstRaw);
        var secondToken = firstRaw.equals(secondRaw) ? firstToken : seedToken(user, secondRaw);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> confirm(firstToken.getId(), firstRaw, barrier));
            var second = pool.submit(() -> confirm(secondToken.getId(), secondRaw, barrier));
            assertThat(first.get(20, TimeUnit.SECONDS)).isNotEqualTo(second.get(20, TimeUnit.SECONDS));
        }
        assertThat(activeTokens()).isEmpty();
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch() + 1);
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    private boolean confirm(String id, String raw, CyclicBarrier barrier) {
        TenantContext.set(TENANT);
        try {
            return transactions.execute(status -> {
                // Both persistence contexts hold the unused token before either confirmation.
                assertThat(resetTokens.findById(id).orElseThrow().isUsed()).isFalse();
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                resets.confirmReset(raw, REPLACEMENT, TENANT);
                return true;
            });
        } catch (InvalidResetTokenException rejected) {
            return false;
        } finally {
            TenantContext.clear();
        }
    }

    private MockHttpServletRequest request(String tenant, String subject) {
        var request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(subject, tenant, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(), Instant.now().plusSeconds(300)));
        return request;
    }

    @Test
    void keyRevocationRespectsTenantAndRollsBackWithTheAccount() {
        var owner = request(TENANT, user.getId());
        var other = request("other", user.getId());
        var generate = new ApiKeyGenerateRequest(null, null, null);
        assertThat(apiKeys.generateApiKey(generate, other).getStatusCode().value()).isEqualTo(401);
        var key = apiKeys.generateApiKey(generate, owner).getBody().apiKey();
        assertThat(stored().getApiKeyHash()).isEqualTo(MfaService.sha256(key));
        assertThat(apiKeys.revokeApiKey(other).getStatusCode().value()).isEqualTo(401);
        transactions.executeWithoutResult(status -> {
            apiKeys.revokeApiKey(owner);
            users.flush();
            assertThat(stored().getApiKeyHash()).isNull();
            status.setRollbackOnly();
        });
        assertThat(stored().getApiKeyHash()).isEqualTo(MfaService.sha256(key));
        apiKeys.revokeApiKey(owner);
        assertThat(stored().getApiKeyHash()).isNull();
    }

    @Test
    void deviceRevocationsRequireBothOwnerAndTenantAndRespectRollback() {
        trusted.createTrustedDevice(user.getId(), TENANT, "browser", "agent", "192.0.2.1");
        var owner = request(TENANT, user.getId());
        String id = devices.listDevices(owner).getBody().getFirst().id();
        for (var other : java.util.List.of(request("other", user.getId()), request(TENANT, "other"))) {
            devices.revokeDevice(id, other);
            devices.revokeAllDevices(other);
        }
        assertThat(devices.listDevices(owner).getBody()).hasSize(1);
        transactions.executeWithoutResult(status -> {
            devices.revokeDevice(id, owner);
            assertThat(devices.listDevices(owner).getBody()).isEmpty();
            status.setRollbackOnly();
        });
        assertThat(devices.listDevices(owner).getBody()).hasSize(1);
        devices.revokeAllDevices(owner);
        assertThat(devices.listDevices(owner).getBody()).isEmpty();
    }

    @Test
    void passwordChangesCommitFailedAttemptsButRevokeSessionsOnlyOnSuccess() {
        var owner = request(TENANT, user.getId());
        var change = new ChangePasswordRequest(PASSWORD, REPLACEMENT);
        assertThat(profile.changePassword(change, request("other", user.getId())).getStatusCode().value())
                .isEqualTo(401);
        assertThat(profile.changePassword(new ChangePasswordRequest("wrong", REPLACEMENT), owner)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(stored().getFailedLoginAttempts()).isOne();
        assertThat(profile.changePassword(new ChangePasswordRequest(PASSWORD, "short"), owner)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(stored().getFailedLoginAttempts()).isZero();
        long generation = epochs.evictionGeneration();
        transactions.executeWithoutResult(status -> {
            assertThat(profile.changePassword(change, owner).getStatusCode().value()).isEqualTo(200);
            assertThat(sessionRows.existsById(sessionId)).isFalse();
            status.setRollbackOnly();
        });
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        assertThat(stored().getPasswordHash()).isEqualTo(user.getPasswordHash());
        assertThat(sessionRows.existsById(sessionId)).isTrue();
        assertThat(profile.changePassword(change, owner).getStatusCode().value()).isEqualTo(200);
        assertThat(stored().getFailedLoginAttempts()).isZero();
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch() + 1);
        assertThat(passwords.verify(REPLACEMENT, stored().getPasswordHash())).isTrue();
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    @Test
    void profileUpdatesAndAccountDeactivationStayScopedToTheOwner() {
        var owner = request(TENANT, user.getId());
        var other = request("other", user.getId());
        var update = new UpdateProfileRequest("  New name  ");
        assertThat(profile.updateProfile(update, other).getStatusCode().value()).isEqualTo(401);
        assertThat(profile.exportData(other).getStatusCode().value()).isEqualTo(401);
        assertThat(stored().getDisplayName()).isEqualTo("Account");
        profile.updateProfile(update, owner);
        assertThat(stored().getDisplayName()).isEqualTo("New name");
        var delete = new DeleteAccountRequest(PASSWORD);
        long generation = epochs.evictionGeneration();
        transactions.executeWithoutResult(status -> {
            assertThat(profile.deleteAccount(delete, owner).getStatusCode().value()).isEqualTo(200);
            assertThat(sessionRows.existsById(sessionId)).isFalse();
            status.setRollbackOnly();
        });
        assertThat(stored().isEnabled()).isTrue();
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        assertThat(sessionRows.existsById(sessionId)).isTrue();
        assertThat(profile.deleteAccount(delete, owner).getStatusCode().value()).isEqualTo(200);
        assertThat(stored().isEnabled()).isFalse();
        assertThat(stored().getSecurityEpoch()).isEqualTo(user.getSecurityEpoch() + 1);
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(sessionRows.existsById(sessionId)).isFalse();
    }

    @Test
    void committedAvatarRetainsOwnedFileAndCompletionEvent() {
        var owner = request(TENANT, user.getId());
        long before = events.latestSequence(TENANT);
        var file = new MockMultipartFile("file", "image.png", "image/png", new byte[]{1, 2, 3});
        assertThat(profile.uploadAvatar(file, owner).getStatusCode().value()).isEqualTo(200);
        var upload = files.findById(stored().getAvatarFileId()).orElseThrow();
        try {
            assertThat(upload.getOwnerId()).isEqualTo(user.getId());
            assertThat(upload.getTenantId()).isEqualTo(TENANT);
            assertThat(storage.exists(upload.getStoragePath())).isTrue();
            assertThat(eventLog.findAfterSequence(TENANT, before)).anyMatch(event ->
                    "upload.completed".equals(event.getEventType()) && user.getId().equals(event.getTargetId())
                            && event.getPayload().contains(upload.getId()));
            profile.deleteAvatar(owner);
            assertThat(stored().getAvatarFileId()).isNull();
            assertThat(storage.exists(upload.getStoragePath())).isTrue();
        } finally {
            storage.delete(upload.getStoragePath());
            files.delete(upload);
        }
    }

    @Test
    void avatarRollbackRemovesTheStoredFileAndProfileReference() {
        var file = new MockMultipartFile("file", "image.png", "image/png", new byte[]{1, 2, 3});
        long before = events.latestSequence(TENANT);
        String path = transactions.execute(status -> {
            assertThat(profile.uploadAvatar(file, request(TENANT, user.getId())).getStatusCode().value())
                    .isEqualTo(200);
            users.flush();
            var upload = files.findById(stored().getAvatarFileId()).orElseThrow();
            assertThat(storage.exists(upload.getStoragePath())).isTrue();
            status.setRollbackOnly();
            return upload.getStoragePath();
        });
        try {
            assertThat(stored().getAvatarFileId()).isNull();
            assertThat(storage.exists(path)).isFalse();
            assertThat(eventLog.findAfterSequence(TENANT, before))
                    .noneMatch(event -> user.getId().equals(event.getTargetId()));
        } finally {
            if (storage.exists(path)) storage.delete(path);
        }
    }
}
