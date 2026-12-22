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
package ai.evacortex.nyravio.artifact;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArtifactRepository extends JpaRepository<Artifact, String> {

    interface Identity {
        String getModelIdentifier();
        String getArtifactId();
    }

    List<Identity> findByThreadIdAndTenantIdAndVersion(String threadId, String tenantId, int version);

    Optional<Artifact> findTopByArtifactIdAndTenantIdOrderByVersionDesc(String artifactId, String tenantId);

    @Query("SELECT a FROM Artifact a WHERE a.threadId = :threadId AND a.tenantId = :tenantId "
            + "AND a.version = (SELECT MAX(a2.version) FROM Artifact a2 "
            + "WHERE a2.artifactId = a.artifactId AND a2.tenantId = a.tenantId) "
            + "ORDER BY a.createdAt ASC")
    List<Artifact> findLatestByThread(@Param("threadId") String threadId,
                                      @Param("tenantId") String tenantId,
                                      Pageable pageable);

    List<Artifact> findAllByArtifactIdAndTenantIdOrderByVersionDesc(
            String artifactId, String tenantId, Pageable pageable);

    Optional<Artifact> findByArtifactIdAndTenantIdAndVersion(String artifactId, String tenantId, int version);

    void deleteAllByThreadIdAndTenantId(String threadId, String tenantId);

    @Modifying
    @Query("DELETE FROM Artifact a WHERE a.threadId IN :threadIds AND a.tenantId = :tenantId")
    int deleteAllByThreadIdInAndTenantId(@Param("threadIds") Collection<String> threadIds,
                                         @Param("tenantId") String tenantId);
}
