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

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DocumentChunkRepository extends JpaRepository<DocumentChunk, String> {

    List<DocumentChunk> findAllByFileIdOrderByChunkIndexAsc(String fileId);

    Page<DocumentChunk> findAllByCorpusIdAndTenantIdOrderByChunkIndexAsc(
            String corpusId, String tenantId, Pageable pageable);

    long countByCorpusId(String corpusId);

    long countByFileId(String fileId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.corpusId = :corpusId")
    void deleteAllByCorpusId(@Param("corpusId") String corpusId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.fileId = :fileId")
    void deleteAllByFileId(@Param("fileId") String fileId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.ingestJobId = :ingestJobId")
    void deleteAllByIngestJobId(@Param("ingestJobId") String ingestJobId);
}
