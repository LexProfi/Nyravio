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
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, String> {

    java.util.List<User> findAllByTenantIdAndIdIn(String tenantId, java.util.Collection<String> ids);

    Optional<User> findByTenantIdAndEmail(String tenantId, String email);

    // Issuance and confirmation serialize on the account, even before the first token exists.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForResetByTenantIdAndEmail(String tenantId, String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForResetByTenantIdAndId(String tenantId, String id);

    // Hibernate targets only the tenant/email key and renders the dialect-specific insert.
    @Modifying
    @Query("""
            insert into User (id, tenantId, email, displayName, passwordHash, role, createdAt, updatedAt)
            values (:#{#user.id}, :#{#user.tenantId}, :#{#user.email}, :#{#user.displayName},
                    :#{#user.passwordHash}, :#{#user.role}, :#{#user.createdAt}, :#{#user.updatedAt})
            on conflict (tenantId, email) do nothing
            """)
    int insertProvisionedUser(@Param("user") User user);

    Optional<User> findByApiKeyHash(String apiKeyHash);

    boolean existsByTenantId(String tenantId);

    long countByTenantId(String tenantId);

    @Query("select u from User u where u.tenantId = :tenant and (locate(:term, lower(u.email)) > 0 "
            + "or locate(:term, lower(u.displayName)) > 0)")
    Page<User> searchDirectory(@Param("tenant") String tenant, @Param("term") String term, Pageable pageable);

    Page<User> findAllByTenantId(String tenantId, Pageable pageable);

    long countByTenantIdAndRole(String tenantId, Role role);

    @Query("SELECT u.securityEpoch FROM User u WHERE u.id = :userId")
    Optional<Long> findSecurityEpochById(String userId);

    @Modifying
    @Transactional
    @Query("UPDATE User u SET u.securityEpoch = u.securityEpoch + 1 WHERE u.id = :userId")
    int incrementSecurityEpoch(String userId);

    @Modifying
    @Transactional
    @Query("UPDATE User u SET u.lastUsedTotpStep = :newStep "
            + "WHERE u.id = :userId AND (u.lastUsedTotpStep IS NULL OR u.lastUsedTotpStep < :newStep)")
    int compareAndSetTotpStep(@Param("userId") String userId, @Param("newStep") long newStep);
}
