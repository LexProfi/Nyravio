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
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface TrustedDeviceRepository extends JpaRepository<TrustedDevice, String> {

    List<TrustedDevice> findAllByUserId(String userId);

    List<TrustedDevice> findAllByUserIdAndTenantId(String userId, String tenantId);

    Optional<TrustedDevice> findByTokenHash(String tokenHash);

    void deleteByIdAndUserId(String id, String userId);

    void deleteByIdAndUserIdAndTenantId(String id, String userId, String tenantId);

    @Modifying
    @Transactional
    void deleteAllByUserId(String userId);

    @Modifying
    @Transactional
    void deleteAllByUserIdAndTenantId(String userId, String tenantId);

    @Modifying
    @Transactional
    @Query("DELETE FROM TrustedDevice d WHERE d.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);
}
