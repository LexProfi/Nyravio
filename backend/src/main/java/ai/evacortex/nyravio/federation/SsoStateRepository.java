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
package ai.evacortex.nyravio.federation;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface SsoStateRepository extends JpaRepository<SsoState, String> {

    @Modifying
    @Transactional
    @Query("DELETE FROM SsoState s WHERE s.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);

    @Modifying
    @Transactional
    @Query("DELETE FROM SsoState s WHERE s.id = :id")
    int consumeById(String id);

    @Modifying
    @Transactional
    @Query("UPDATE SsoState s SET s.userId = :userId, s.nonce = :nonce WHERE s.id = :id AND s.userId IS NULL")
    int claimForUser(String id, String userId, String nonce);
}
