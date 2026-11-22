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
package ai.evacortex.nyravio.toolserver;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PersonalToolServerRepository
        extends JpaRepository<PersonalToolServer, String> {

    List<PersonalToolServer> findByTenantIdAndUserIdOrderByCreatedAtAsc(
            String tenantId, String userId, Pageable pageable);

    Optional<PersonalToolServer> findByIdAndTenantIdAndUserId(
            String id, String tenantId, String userId);

    long countByTenantIdAndUserId(
            String tenantId, String userId);

    long countByTenantId(String tenantId);

    boolean existsByTenantIdAndUserIdAndDisplayNameIgnoreCase(
            String tenantId, String userId, String displayName);

    Optional<PersonalToolServer> findByTenantIdAndUserIdAndDisplayNameIgnoreCase(
            String tenantId, String userId, String displayName);

    List<PersonalToolServer> findByTenantIdAndUserIdAndEnabledTrueOrderByCreatedAtAsc(
            String tenantId, String userId, Pageable pageable);

    List<PersonalToolServer> findByAuthCredentialIsNotNull(Pageable pageable);

    @Query("SELECT s FROM PersonalToolServer s "
            + "WHERE s.authCredential IS NOT NULL AND s.id > :lastId "
            + "ORDER BY s.id ASC")
    List<PersonalToolServer> findCredentialedAfterId(
            @Param("lastId") String lastId, Pageable pageable);
}
