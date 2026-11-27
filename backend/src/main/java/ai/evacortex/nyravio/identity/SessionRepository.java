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
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SessionRepository extends JpaRepository<Session, String>, BulkRevocationOperations {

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
    @Query("DELETE FROM Session s WHERE s.userId = :userId")
    void deleteAllByUserId(@Param("userId") String userId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.userId = :userId AND s.tenantId = :tenantId")
    void deleteAllByUserIdAndTenantId(@Param("userId") String userId, @Param("tenantId") String tenantId);

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);

    long countByUserIdAndTenantIdAndExpiresAtAfter(String userId, String tenantId, Instant now);

    @Query("SELECT s.id FROM Session s WHERE s.id IN :ids")
    Set<String> findExistingIds(@Param("ids") Collection<String> ids);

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

    @Modifying
    @Transactional
    @Query("DELETE FROM Session s WHERE s.id IN :ids")
    int evictByIds(@Param("ids") Collection<String> ids);

    boolean existsByIdAndExpiresAtAfter(String id, Instant now);

    @Query(value = "SELECT s.id AS sessionId, u.security_epoch AS epoch, u.enabled AS enabled "
            + "FROM sessions s JOIN users u ON s.user_id = u.id "
            + "WHERE s.id = :sessionId AND s.expires_at > NOW() "
            + "AND u.id = :userId AND u.tenant_id = :tenantId "
            + "AND NOT EXISTS (SELECT 1 FROM token_revocations r "
            + "WHERE r.jti = :jti AND r.expires_at > NOW())",
            nativeQuery = true)
    Optional<AuthoritativeSessionCheck> findAuthoritativeState(
            @Param("sessionId") String sessionId,
            @Param("userId") String userId,
            @Param("tenantId") String tenantId,
            @Param("jti") String jti);

}
