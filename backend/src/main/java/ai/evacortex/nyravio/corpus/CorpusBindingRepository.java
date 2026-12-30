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
package ai.evacortex.nyravio.corpus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CorpusBindingRepository extends JpaRepository<CorpusBinding, String> {

    List<CorpusBinding> findAllByProjectIdAndTenantId(String projectId, String tenantId);

    List<CorpusBinding> findAllByProjectIdAndTenantIdAndCorpusIdIn(
            String projectId, String tenantId, Collection<String> corpusIds);

    Optional<CorpusBinding> findByProjectIdAndCorpusIdAndTenantId(
            String projectId, String corpusId, String tenantId);

    void deleteByProjectIdAndCorpusIdAndTenantId(
            String projectId, String corpusId, String tenantId);

    @Modifying
    @Query("DELETE FROM CorpusBinding b WHERE b.corpusId = :corpusId AND b.tenantId = :tenantId")
    int deleteAllByCorpusIdBulk(@Param("corpusId") String corpusId,
                                @Param("tenantId") String tenantId);


    @Query("""
            select p.id as id, p.name as name, p.archived as archived
              from CorpusBinding b join Project p on p.id=b.projectId and p.tenantId=b.tenantId
              join Corpus c on c.id=b.corpusId and c.tenantId=b.tenantId
              where b.tenantId=:tenant and b.corpusId=:corpus and b.grantedBy=:owner and c.ownerId=:owner
              order by p.name, p.id
            """)
    org.springframework.data.domain.Page<ProjectGrantView> grants(@Param("tenant") String tenant,
            @Param("owner") String owner, @Param("corpus") String corpus, org.springframework.data.domain.Pageable page);
}
