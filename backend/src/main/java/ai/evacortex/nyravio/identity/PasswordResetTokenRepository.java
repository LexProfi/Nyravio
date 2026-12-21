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
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, String> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    @Query("SELECT COUNT(t) > 0 FROM PasswordResetToken t WHERE t.id = :id AND t.tenantId = :tenantId "
            + "AND t.usedAt IS NULL AND t.expiresAt >= :now")
    boolean isActive(String id, String tenantId, Instant now);

    @Modifying
    @Query("UPDATE PasswordResetToken t SET t.usedAt = :now WHERE t.tenantId = :tenantId "
            + "AND t.userId = :userId AND t.usedAt IS NULL AND t.expiresAt >= :now")
    int invalidateActive(String tenantId, String userId, Instant now);

    @Modifying
    @Query("UPDATE PasswordResetToken t SET t.usedAt = :now WHERE t.id = :id "
            + "AND t.tenantId = :tenantId AND t.usedAt IS NULL AND t.expiresAt >= :now")
    int consume(String id, String tenantId, Instant now);
}
