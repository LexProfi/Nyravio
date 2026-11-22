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
}
