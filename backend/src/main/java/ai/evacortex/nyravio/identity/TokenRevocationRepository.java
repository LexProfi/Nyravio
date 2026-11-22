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
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface TokenRevocationRepository extends JpaRepository<TokenRevocation, String> {

    boolean existsByJti(String jti);

    @Query("SELECT t.jti FROM TokenRevocation t WHERE t.expiresAt > :now")
    List<String> findActiveJtis(Instant now, Pageable pageable);

    long countByExpiresAtAfter(Instant now);

    @Modifying
    @Transactional
    @Query("DELETE FROM TokenRevocation t WHERE t.expiresAt < :cutoff")
    int deleteExpiredBefore(Instant cutoff);
}
