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

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GeneratedImageRepository
        extends JpaRepository<GeneratedImage, String> {

    Page<GeneratedImage> findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc(
            String tenantId, String threadId, String userId, Pageable pageable);

    @Modifying
    @Query(value = "insert into image_removals(image_id,thread_id,tenant_id,user_id) values (?1,?2,?3,?4)", nativeQuery = true)
    void recordRemoval(String id, String thread, String tenant, String user);

    @Query(value = "select thread_id from image_removals where image_id=?1 and tenant_id=?2 and user_id=?3", nativeQuery = true)
    java.util.Optional<String> removedFrom(String id, String tenant, String user);

    @Query(value = """
            select d.model_id from image_dispatch d join generated_images i on i.dispatch_id=d.id
            where i.id=?1 and i.tenant_id=?2 and d.tenant_id=i.tenant_id and d.user_id=i.user_id
            """, nativeQuery = true)
    String model(String id, String tenant);

    long countByTenantIdAndCreatedAtAfter(
            String tenantId, Instant after);

    long countByTenantIdAndUserIdAndCreatedAtAfter(
            String tenantId, String userId, Instant after);

    java.util.Optional<GeneratedImage> findByIdAndTenantId(
            String id, String tenantId);
}
