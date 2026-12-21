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
package ai.evacortex.nyravio.imagegen;

import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GeneratedImageRepository
        extends JpaRepository<GeneratedImage, String> {

    Page<GeneratedImage> findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc(
            String tenantId, String threadId, String userId, Pageable pageable);

    long countByTenantIdAndCreatedAtAfter(
            String tenantId, Instant after);

    long countByTenantIdAndUserIdAndCreatedAtAfter(
            String tenantId, String userId, Instant after);

    java.util.Optional<GeneratedImage> findByIdAndTenantId(
            String id, String tenantId);
}
