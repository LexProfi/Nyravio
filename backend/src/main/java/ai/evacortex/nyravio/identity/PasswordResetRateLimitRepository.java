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
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface PasswordResetRateLimitRepository extends JpaRepository<PasswordResetRateLimit, String> {

    // Reserve a slot even for unknown email addresses, which have no user row to lock.
    @Modifying
    @Query("""
            insert into PasswordResetRateLimit as r (id, tenantId, emailHash, windowStart, attemptCount)
            values (:#{#attempt.id}, :#{#attempt.tenantId}, :#{#attempt.emailHash}, :#{#attempt.windowStart}, 1)
            on conflict (tenantId, emailHash, windowStart)
            do update set attemptCount = r.attemptCount + 1 where r.attemptCount < :maxAttempts
            """)
    int recordAttempt(PasswordResetRateLimit attempt, int maxAttempts);

    @Modifying
    @Transactional
    @Query("DELETE FROM PasswordResetRateLimit r WHERE r.windowStart < :cutoff")
    int deleteExpiredBefore(Instant cutoff);
}
