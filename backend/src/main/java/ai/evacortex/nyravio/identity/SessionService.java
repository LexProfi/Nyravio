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

import ai.evacortex.nyravio.event.ConnectionRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    /** Cap for UI session listing and eviction — not used for bulk revocation. */
    private static final Pageable SESSION_LIST_CAP = PageRequest.of(0, 1_000);

    private final SessionRepository sessionRepository;
    private final TokenRevocationRepository revocationRepository;
    private final TokenRevocationCacheService revocationCache;
    private final SessionExistenceCacheService sessionExistenceCache;
    private final ConnectionRegistry connectionRegistry;
    private final SessionLockService sessionLock;
    private final IdentityProperties properties;

    public SessionService(SessionRepository sessionRepository,
                          TokenRevocationRepository revocationRepository,
                          TokenRevocationCacheService revocationCache,
                          SessionExistenceCacheService sessionExistenceCache,
                          ConnectionRegistry connectionRegistry,
                          SessionLockService sessionLock,
                          IdentityProperties properties) {
        this.sessionRepository = sessionRepository;
        this.revocationRepository = revocationRepository;
        this.revocationCache = revocationCache;
        this.sessionExistenceCache = sessionExistenceCache;
        this.connectionRegistry = connectionRegistry;
        this.sessionLock = sessionLock;
        this.properties = properties;
    }

    @Transactional
    public Session createSession(String sessionId, String userId, String tenantId, String refreshJti,
                                 String accessJti, String userAgent, String ipAddress, Instant expiresAt) {
        sessionLock.acquireUserSessionLock(userId, tenantId);
        int maxSessions = resolveMaxSessions();
        if (maxSessions > 0) {
            evictOldestIfNeeded(userId, tenantId, maxSessions);
        }

        Session session = new Session(sessionId, userId, tenantId, refreshJti, accessJti, userAgent, ipAddress, expiresAt);
        return sessionRepository.save(session);
    }

    public List<SessionResponse> listActiveSessions(String userId, String tenantId, String currentAccessJti) {
        Instant now = Instant.now();
        List<Session> sessions = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(userId, tenantId, now, SESSION_LIST_CAP);

        return sessions.stream()
                .map(s -> new SessionResponse(
                        s.getId(),
                        s.getUserAgent(),
                        s.getIpAddress(),
                        s.getCreatedAt(),
                        s.getLastActiveAt(),
                        s.getExpiresAt(),
                        s.getAccessTokenJti().equals(currentAccessJti)))
                .toList();
    }

    @Transactional
    public void revokeSession(String sessionId, String userId, String tenantId) {
        sessionLock.acquireUserSessionLock(userId, tenantId);
        sessionRepository.findById(sessionId)
                .filter(s -> s.getUserId().equals(userId) && s.getTenantId().equals(tenantId))
                .ifPresent(session -> {
                    revokeSessionTokens(session);
                    sessionRepository.delete(session);
                    evictSessionExistenceCacheAfterCommit(sessionId);
                    disconnectBySessionAfterCommit(tenantId, sessionId);
                    log.info("Session revoked (sessionId={}, userId={})", sessionId, userId);
                });
    }

    /**
     * Revoke a session by its ID alone — looks up userId and tenantId from
     * the session entity. Used for client-side logout retry where no Bearer
     * or cookie credentials are available, only the stored sessionId.
     * Returns true if the session was found and revoked.
     */
    @Transactional
    public boolean revokeSessionById(String sessionId) {
        return sessionRepository.findById(sessionId)
                .map(session -> {
                    sessionLock.acquireUserSessionLock(session.getUserId(), session.getTenantId());
                    revokeSessionTokens(session);
                    sessionRepository.delete(session);
                    evictSessionExistenceCacheAfterCommit(sessionId);
                    disconnectBySessionAfterCommit(session.getTenantId(), sessionId);
                    log.info("Session revoked by ID (sessionId={}, userId={})",
                            sessionId, session.getUserId());
                    return true;
                })
                .orElse(false);
    }

    /**
     * Revoke ALL sessions except the specified one. Uses database-driven
     * bulk INSERT to guarantee completeness regardless of session count.
     */
    @Transactional
    public void revokeAllExcept(String userId, String tenantId, String currentSessionId) {
        sessionLock.acquireUserSessionLock(userId, tenantId);
        sessionRepository.bulkRevokeTokensExcluding(userId, tenantId, currentSessionId);
        sessionRepository.deleteByUserIdAndTenantIdExcluding(userId, tenantId, currentSessionId);
        invalidateCacheAfterCommit();
        disconnectUserExceptSessionAfterCommit(tenantId, userId, currentSessionId);
        log.info("All sessions revoked except current (userId={}, kept={})", userId, currentSessionId);
    }

    /**
     * Revoke ALL sessions for the user. Uses database-driven bulk INSERT
     * to guarantee completeness regardless of session count.
     */
    @Transactional
    public void revokeAllForUser(String userId, String tenantId) {
        sessionLock.acquireUserSessionLock(userId, tenantId);
        sessionRepository.bulkRevokeTokens(userId, tenantId);
        sessionRepository.deleteAllByUserIdAndTenantId(userId, tenantId);
        invalidateCacheAfterCommit();
        disconnectUserAfterCommit(tenantId, userId);
        log.info("All sessions revoked (userId={})", userId);
    }

    public Optional<String> findCurrentSessionId(String accessTokenJti, String tenantId) {
        return sessionRepository.findByAccessTokenJtiAndTenantId(accessTokenJti, tenantId)
                .map(Session::getId);
    }

    /**
     * Atomically find the current session and revoke all others in a single
     * transaction. Prevents the TOCTOU race where a concurrent refresh
     * between the session lookup and the bulk revocation could cause the
     * refreshed (current) session to be revoked as well.
     *
     * @return {@code true} if the current session was found and others were revoked
     */
    @Transactional
    public boolean revokeAllOtherSessions(String accessTokenJti, String userId, String tenantId) {
        Optional<String> currentId = findCurrentSessionId(accessTokenJti, tenantId);
        if (currentId.isEmpty()) {
            return false;
        }
        revokeAllExcept(userId, tenantId, currentId.get());
        return true;
    }

    /**
     * Atomic token rotation with full revocation of old tokens.
     *
     * <p>Acquires a pessimistic write lock on the session row matched by
     * {@code oldRefreshJti}, atomically reading the old access JTI and
     * updating both token JTIs in a single locked window. This eliminates
     * the TOCTOU between the read and the update that the previous
     * SELECT + CAS UPDATE pattern had.
     *
     * <p>Returns the stable session ID from the locked row. This is the
     * authoritative session identity for the new tokens — it does not
     * change across rotations and is correct for both legacy and modern
     * refresh tokens. The caller must embed this ID in the new JWT.
     *
     * @return the session ID on success, or empty if the session was already
     *         rotated, deleted, or expired
     */
    @Transactional
    public Optional<String> rotateSessionTokens(String oldRefreshJti, String newRefreshJti,
                                                String newAccessJti, String tenantId,
                                                String userId, Instant oldRefreshExpiresAt,
                                                Instant newRefreshExpiresAt) {
        sessionLock.acquireUserSessionLock(userId, tenantId);
        Instant now = Instant.now();
        Optional<Session> locked = sessionRepository
                .findAndLockForRotation(oldRefreshJti, tenantId, now);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        Session session = locked.get();

        if (!session.getUserId().equals(userId)) {
            log.warn("Refresh rejected: userId mismatch (session={}, token={})",
                    session.getUserId(), userId);
            return Optional.empty();
        }

        String oldAccessJti = session.getAccessTokenJti();

        session.setRefreshTokenJti(newRefreshJti);
        session.setAccessTokenJti(newAccessJti);
        session.setLastActiveAt(now);
        session.setExpiresAt(newRefreshExpiresAt);

        // Revoke old refresh token
        revocationRepository.save(new TokenRevocation(
                oldRefreshJti, userId, tenantId, oldRefreshExpiresAt));

        // Revoke old access token to close the token-reuse window.
        if (oldAccessJti != null) {
            revocationRepository.save(new TokenRevocation(
                    oldAccessJti, userId, tenantId,
                    now.plusSeconds(properties.accessTokenSeconds())));
        }

        invalidateCacheAfterCommit();
        return Optional.of(session.getId());
    }

    @Transactional
    public int purgeExpired() {
        return sessionRepository.deleteExpiredBefore(Instant.now());
    }

    private void evictOldestIfNeeded(String userId, String tenantId, int maxSessions) {
        Instant now = Instant.now();
        long activeCount = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(userId, tenantId, now);
        if (activeCount < maxSessions) {
            return;
        }
        int toEvict = (int) (activeCount - maxSessions + 1);
        List<Session> candidates = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(
                        userId, tenantId, now, PageRequest.of(0, toEvict));
        if (candidates.isEmpty()) {
            return;
        }
        List<String> ids = candidates.stream().map(Session::getId).toList();
        int deleted = sessionRepository.evictByIds(ids);
        if (deleted > 0) {
            for (Session evicted : candidates) {
                revokeSessionTokens(evicted);
            }
            log.info("Evicted {} sessions (FIFO, userId={})", deleted, userId);
        }
    }

    /**
     * Revoke tokens for a single session. Used by individual revocation
     * and FIFO eviction where the session is already loaded.
     */
    private void revokeSessionTokens(Session session) {
        revocationRepository.save(new TokenRevocation(
                session.getRefreshTokenJti(), session.getUserId(),
                session.getTenantId(), session.getExpiresAt()));
        revocationRepository.save(new TokenRevocation(
                session.getAccessTokenJti(), session.getUserId(),
                session.getTenantId(), session.getExpiresAt()));
        invalidateCacheAfterCommit();
    }

    /**
     * Schedule SSE connection termination AFTER the current transaction
     * commits. This ensures tokens are revoked in the DB before the
     * client's reconnect attempt hits the auth filter.
     */
    private void disconnectBySessionAfterCommit(String tenantId, String sessionId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            connectionRegistry.disconnectBySession(tenantId, sessionId);
                        }
                    });
        } else {
            connectionRegistry.disconnectBySession(tenantId, sessionId);
        }
    }

    private void disconnectUserExceptSessionAfterCommit(String tenantId, String userId,
                                                         String keepSessionId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            connectionRegistry.disconnectUserExceptSession(tenantId, userId, keepSessionId);
                        }
                    });
        } else {
            connectionRegistry.disconnectUserExceptSession(tenantId, userId, keepSessionId);
        }
    }

    private void disconnectUserAfterCommit(String tenantId, String userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            connectionRegistry.disconnectUser(tenantId, userId, null);
                        }
                    });
        } else {
            connectionRegistry.disconnectUser(tenantId, userId, null);
        }
    }

    /**
     * Schedule revocation cache invalidation AFTER the current transaction
     * commits. This ensures the DB fallback in the cache reads committed
     * revocation records rather than uncommitted ones.
     */
    private void invalidateCacheAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            revocationCache.invalidate();
                            sessionExistenceCache.invalidateAll();
                        }
                    });
        } else {
            revocationCache.invalidate();
            sessionExistenceCache.invalidateAll();
        }
    }

    public void invalidateRevocationCacheAfterCommit() {
        invalidateCacheAfterCommit();
    }

    private void evictSessionExistenceCacheAfterCommit(String sessionId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            sessionExistenceCache.evict(sessionId);
                        }
                    });
        } else {
            sessionExistenceCache.evict(sessionId);
        }
    }

    /**
     * Cross-instance SSE revocation poller. Periodically checks whether
     * sessions with active SSE connections still exist in the database.
     * When a session has been deleted by another instance (or this one),
     * the corresponding SSE connections are disconnected.
     *
     * <p>JVM-local {@code revokedSessions} in {@link ConnectionRegistry}
     * still provides instant same-instance revocation. This poller closes
     * the multi-instance gap with bounded latency.
     */
    @Scheduled(fixedDelay = 60_000)
    void pollForRevokedSseSessions() {
        Map<String, Set<String>> activeByTenant = connectionRegistry.activeSessionsByTenant();
        Set<String> allSessionIds = activeByTenant.values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toSet());
        if (allSessionIds.isEmpty()) {
            return;
        }

        Set<String> existing = sessionRepository.findExistingIds(allSessionIds);

        for (var entry : activeByTenant.entrySet()) {
            String tenantId = entry.getKey();
            for (String sessionId : entry.getValue()) {
                if (!existing.contains(sessionId)
                        && !connectionRegistry.isSessionRevoked(sessionId)) {
                    log.info("Cross-instance revocation detected: disconnecting session {} (tenant={})",
                            sessionId, tenantId);
                    connectionRegistry.disconnectBySession(tenantId, sessionId);
                }
            }
        }
    }

    private int resolveMaxSessions() {
        int configured = properties.maxSessionsPerUser();
        if (configured > 0) {
            return configured;
        }
        if (configured == 0) {
            return properties.defaultMultiTenantMaxSessions();
        }
        return -1;
    }
}
