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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final Pageable SESSION_CAP = PageRequest.of(0, 1_000);

    private final SessionRepository sessionRepository;
    private final TokenRevocationRepository revocationRepository;
    private final TokenRevocationCacheService revocationCache;
    private final IdentityProperties properties;

    public SessionService(SessionRepository sessionRepository,
                          TokenRevocationRepository revocationRepository,
                          TokenRevocationCacheService revocationCache,
                          IdentityProperties properties) {
        this.sessionRepository = sessionRepository;
        this.revocationRepository = revocationRepository;
        this.revocationCache = revocationCache;
        this.properties = properties;
    }

    @Transactional
    public Session createSession(String userId, String tenantId, String refreshJti, String accessJti,
                                 String userAgent, String ipAddress, Instant expiresAt) {
        int maxSessions = resolveMaxSessions();
        if (maxSessions > 0) {
            evictOldestIfNeeded(userId, tenantId, maxSessions);
        }

        Session session = new Session(userId, tenantId, refreshJti, accessJti, userAgent, ipAddress, expiresAt);
        return sessionRepository.save(session);
    }

    public List<SessionResponse> listActiveSessions(String userId, String tenantId, String currentAccessJti) {
        Instant now = Instant.now();
        List<Session> sessions = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(userId, tenantId, now, SESSION_CAP);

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
        sessionRepository.findById(sessionId)
                .filter(s -> s.getUserId().equals(userId) && s.getTenantId().equals(tenantId))
                .ifPresent(session -> {
                    revokeSessionTokens(session);
                    sessionRepository.delete(session);
                    log.info("Session revoked (sessionId={}, userId={})", sessionId, userId);
                });
    }

    @Transactional
    public void revokeAllExcept(String userId, String tenantId, String currentSessionId) {
        List<Session> active = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(userId, tenantId, Instant.now(), SESSION_CAP);

        for (Session session : active) {
            if (!session.getId().equals(currentSessionId)) {
                revokeSessionTokens(session);
            }
        }

        sessionRepository.deleteByUserIdAndTenantIdExcluding(userId, tenantId, currentSessionId);
        log.info("All sessions revoked except current (userId={}, kept={})", userId, currentSessionId);
    }

    @Transactional
    public void revokeAllForUser(String userId, String tenantId) {
        List<Session> active = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(userId, tenantId, Instant.now(), SESSION_CAP);

        for (Session session : active) {
            revokeSessionTokens(session);
        }

        sessionRepository.deleteAllByUserIdAndTenantId(userId, tenantId);
        log.info("All sessions revoked (userId={})", userId);
    }

    public Optional<String> findCurrentSessionId(String accessTokenJti, String tenantId) {
        return sessionRepository.findByAccessTokenJtiAndTenantId(accessTokenJti, tenantId)
                .map(Session::getId);
    }

    @Transactional
    public void updateSessionTokens(String oldRefreshJti, String newRefreshJti,
                                    String newAccessJti, String tenantId) {
        sessionRepository.findByRefreshTokenJtiAndTenantId(oldRefreshJti, tenantId)
                .ifPresent(session -> {
                    session.setRefreshTokenJti(newRefreshJti);
                    session.setAccessTokenJti(newAccessJti);
                    session.setLastActiveAt(Instant.now());
                    sessionRepository.save(session);
                });
    }

    @Transactional
    public int purgeExpired() {
        return sessionRepository.deleteExpiredBefore(Instant.now());
    }

    private void evictOldestIfNeeded(String userId, String tenantId, int maxSessions) {
        Instant now = Instant.now();
        List<Session> active = sessionRepository
                .findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(userId, tenantId, now, SESSION_CAP);

        while (active.size() >= maxSessions) {
            Session oldest = active.removeFirst();
            revokeSessionTokens(oldest);
            sessionRepository.delete(oldest);
            log.info("Session evicted (FIFO, sessionId={}, userId={})", oldest.getId(), userId);
        }
    }

    private void revokeSessionTokens(Session session) {
        revocationRepository.save(new TokenRevocation(
                session.getRefreshTokenJti(), session.getUserId(),
                session.getTenantId(), session.getExpiresAt()));
        revocationRepository.save(new TokenRevocation(
                session.getAccessTokenJti(), session.getUserId(),
                session.getTenantId(), session.getExpiresAt()));
        revocationCache.invalidate();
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
