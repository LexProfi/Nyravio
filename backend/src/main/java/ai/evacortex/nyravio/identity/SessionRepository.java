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
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SessionRepository extends JpaRepository<Session, String> {

    List<Session> findByUserIdAndTenantIdAndExpiresAtAfterOrderByCreatedAtAsc(
            String userId, String tenantId, Instant now, Pageable pageable);

    Optional<Session> findByAccessTokenJti(String accessTokenJti);

    Optional<Session> findByAccessTokenJtiAndTenantId(String accessTokenJti, String tenantId);

    Optional<Session> findByRefreshTokenJti(String refreshTokenJti);

    Optional<Session> findByRefreshTokenJtiAndTenantId(String refreshTokenJti, String tenantId);

    void deleteByIdAndUserId(String id, String userId);

    List<Session> findByUserIdAndExpiresAtAfterOrderByCreatedAtAsc(
            String userId, Instant now, Pageable pageable);

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.userId = :userId AND s.id <> :excludeId")
    int deleteByUserIdExcluding(String userId, String excludeId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.userId = :userId AND s.tenantId = :tenantId AND s.id <> :excludeId")
    int deleteByUserIdAndTenantIdExcluding(String userId, String tenantId, String excludeId);

    @Modifying
    @Transactional
    void deleteAllByUserId(String userId);

    @Modifying
    @Transactional
    void deleteAllByUserIdAndTenantId(String userId, String tenantId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);

    long countByUserIdAndTenantIdAndExpiresAtAfter(String userId, String tenantId, Instant now);

    /**
     * Atomic CAS for refresh token rotation. Only succeeds if the session's
     * current refresh JTI matches {@code oldRefreshJti} and the session has
     * not expired. Returns 0 if the session was already rotated, deleted,
     * or expired — preventing concurrent double-issue.
     */
    @Modifying
    @Transactional
    @Query("UPDATE Session s SET s.refreshTokenJti = :newRefreshJti, "
            + "s.accessTokenJti = :newAccessJti, s.lastActiveAt = :now "
            + "WHERE s.refreshTokenJti = :oldRefreshJti "
            + "AND s.tenantId = :tenantId AND s.expiresAt > :now")
    int rotateTokens(@Param("oldRefreshJti") String oldRefreshJti,
                     @Param("newRefreshJti") String newRefreshJti,
                     @Param("newAccessJti") String newAccessJti,
                     @Param("tenantId") String tenantId,
                     @Param("now") Instant now);

    /**
     * Bulk-create revocation records for ALL access and refresh JTIs belonging
     * to sessions of the specified user/tenant. Uses INSERT...SELECT to avoid
     * loading sessions into application memory. NOT EXISTS prevents conflicts
     * with previously revoked tokens.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
            + "SELECT s.access_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND NOT EXISTS (SELECT 1 FROM token_revocations t WHERE t.jti = s.access_token_jti) "
            + "UNION ALL "
            + "SELECT s.refresh_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND NOT EXISTS (SELECT 1 FROM token_revocations t WHERE t.jti = s.refresh_token_jti)",
            nativeQuery = true)
    int bulkRevokeTokens(@Param("userId") String userId,
                         @Param("tenantId") String tenantId);

    /**
     * Same as {@link #bulkRevokeTokens} but excludes one session (the current one).
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO token_revocations (jti, user_id, tenant_id, expires_at, created_at) "
            + "SELECT s.access_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND s.id <> :excludeId "
            + "AND NOT EXISTS (SELECT 1 FROM token_revocations t WHERE t.jti = s.access_token_jti) "
            + "UNION ALL "
            + "SELECT s.refresh_token_jti, s.user_id, s.tenant_id, s.expires_at, NOW() "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND s.id <> :excludeId "
            + "AND NOT EXISTS (SELECT 1 FROM token_revocations t WHERE t.jti = s.refresh_token_jti)",
            nativeQuery = true)
    int bulkRevokeTokensExcluding(@Param("userId") String userId,
                                   @Param("tenantId") String tenantId,
                                   @Param("excludeId") String excludeId);
}
