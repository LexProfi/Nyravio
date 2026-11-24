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

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
     * Acquire a pessimistic write lock on the session matched by its current
     * refresh JTI. Only returns a session that is not yet expired. Used by
     * {@link SessionService#rotateSessionTokens} to atomically read the old
     * access JTI and update both token JTIs in a single locked window.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Session s WHERE s.refreshTokenJti = :jti "
            + "AND s.tenantId = :tenantId AND s.expiresAt > :now")
    Optional<Session> findAndLockForRotation(@Param("jti") String refreshTokenJti,
                                             @Param("tenantId") String tenantId,
                                             @Param("now") Instant now);

    /**
     * Atomic single-row delete that returns the affected-row count. Used by
     * FIFO eviction to guard against concurrent eviction of the same session.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.id = :id")
    int evictById(@Param("id") String id);

    /**
     * Bulk-create revocation records for ALL access and refresh JTIs belonging
     * to sessions of the specified user/tenant. Uses MERGE (SQL:2016) to make
     * the operation idempotent: existing revocation records are skipped,
     * preventing unique violations when concurrent revocations race.
     * MERGE is portable across PostgreSQL 15+ and H2.
     */
    @Modifying
    @Transactional
    @Query(value = "MERGE INTO token_revocations t "
            + "USING (SELECT s.access_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId) src "
            + "ON t.jti = src.jti "
            + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
            + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())",
            nativeQuery = true)
    int bulkRevokeAccessTokens(@Param("userId") String userId,
                               @Param("tenantId") String tenantId);

    @Modifying
    @Transactional
    @Query(value = "MERGE INTO token_revocations t "
            + "USING (SELECT s.refresh_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId) src "
            + "ON t.jti = src.jti "
            + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
            + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())",
            nativeQuery = true)
    int bulkRevokeRefreshTokens(@Param("userId") String userId,
                                @Param("tenantId") String tenantId);

    default int bulkRevokeTokens(String userId, String tenantId) {
        return bulkRevokeAccessTokens(userId, tenantId)
                + bulkRevokeRefreshTokens(userId, tenantId);
    }

    /**
     * Same as individual revocation methods but excludes one session (the current one).
     */
    @Modifying
    @Transactional
    @Query(value = "MERGE INTO token_revocations t "
            + "USING (SELECT s.access_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND s.id <> :excludeId) src "
            + "ON t.jti = src.jti "
            + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
            + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())",
            nativeQuery = true)
    int bulkRevokeAccessTokensExcluding(@Param("userId") String userId,
                                        @Param("tenantId") String tenantId,
                                        @Param("excludeId") String excludeId);

    @Modifying
    @Transactional
    @Query(value = "MERGE INTO token_revocations t "
            + "USING (SELECT s.refresh_token_jti AS jti, s.user_id, s.tenant_id, s.expires_at "
            + "FROM sessions s WHERE s.user_id = :userId AND s.tenant_id = :tenantId "
            + "AND s.id <> :excludeId) src "
            + "ON t.jti = src.jti "
            + "WHEN NOT MATCHED THEN INSERT (jti, user_id, tenant_id, expires_at, created_at) "
            + "VALUES (src.jti, src.user_id, src.tenant_id, src.expires_at, NOW())",
            nativeQuery = true)
    int bulkRevokeRefreshTokensExcluding(@Param("userId") String userId,
                                         @Param("tenantId") String tenantId,
                                         @Param("excludeId") String excludeId);

    default int bulkRevokeTokensExcluding(String userId, String tenantId, String excludeId) {
        return bulkRevokeAccessTokensExcluding(userId, tenantId, excludeId)
                + bulkRevokeRefreshTokensExcluding(userId, tenantId, excludeId);
    }
}
