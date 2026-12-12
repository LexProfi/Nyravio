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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface DocumentChunkRepository extends JpaRepository<DocumentChunk, String> {

    Page<DocumentChunk> findAllByCorpusIdAndTenantIdOrderByChunkIndexAsc(
            String corpusId, String tenantId, Pageable pageable);

    Page<DocumentChunk> findAllByFileIdAndCorpusIdOrderByChunkIndexAsc(
            String fileId, String corpusId, Pageable pageable);

    long countByCorpusIdAndTenantId(String corpusId, String tenantId);

    interface LiveChunk {
        String getChunkId();
        String getCorpusId();
        String getFileId();
        int getChunkIndex();
        String getTextContent();
        String getFileName();
    }

    @Query("""
            SELECT c.id AS chunkId, c.corpusId AS corpusId, c.fileId AS fileId,
                   c.chunkIndex AS chunkIndex, c.textContent AS textContent,
                   f.originalFilename AS fileName
            FROM DocumentChunk c
            JOIN FileUpload f ON f.id = c.fileId AND f.tenantId = c.tenantId
                AND f.corpusId = c.corpusId
            WHERE c.tenantId = :tenantId AND c.id IN :chunkIds AND c.embedding IS NOT NULL
                AND f.status = ai.evacortex.nyravio.upload.FileUploadStatus.READY
                AND f.ingestionStatus IN ('INDEXED', 'PARTIALLY_INDEXED')
            """)
    List<LiveChunk> findLiveChunks(@Param("tenantId") String tenantId,
                                  @Param("chunkIds") Collection<String> chunkIds);

    long countByFileId(String fileId);

    @Query("SELECT c.corpusId, COUNT(c) FROM DocumentChunk c "
            + "WHERE c.corpusId IN :corpusIds "
            + "AND c.tenantId = :tenantId "
            + "GROUP BY c.corpusId")
    List<Object[]> countChunksByCorpusIds(
            @Param("corpusIds") Collection<String> corpusIds,
            @Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.corpusId = :corpusId AND c.tenantId = :tenantId")
    void deleteAllByCorpusId(@Param("corpusId") String corpusId,
                             @Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.fileId = :fileId AND c.tenantId = :tenantId")
    void deleteAllByFileId(@Param("fileId") String fileId,
                           @Param("tenantId") String tenantId);

    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.ingestJobId = :ingestJobId AND c.tenantId = :tenantId")
    void deleteAllByIngestJobId(@Param("ingestJobId") String ingestJobId,
                                @Param("tenantId") String tenantId);

    /**
     * Cosine similarity search using pgvector's {@code <=>} operator.
     *
     * <p>Returns chunks ordered by descending similarity (1 - cosine distance)
     * from corpora accessible to the caller. Only chunks with a non-null
     * embedding are considered.
     *
     * <p><strong>PostgreSQL-only</strong> — requires the pgvector extension.
     * For H2 tests, this method is not invoked (mocked at the service layer).
     */
    @Query(value = """
            SELECT dc.id, dc.tenant_id, dc.file_id, dc.corpus_id,
                   dc.ingest_job_id, dc.chunk_index, dc.text_content,
                   dc.char_offset, dc.char_length, dc.embedding, dc.created_at,
                   1 - (dc.embedding <=> cast(:queryVector AS vector)) AS similarity
            FROM document_chunks dc
            WHERE dc.tenant_id = :tenantId
              AND dc.corpus_id IN (:corpusIds)
              AND dc.embedding IS NOT NULL
            ORDER BY dc.embedding <=> cast(:queryVector AS vector)
            LIMIT :maxResults
            """, nativeQuery = true)
    List<Object[]> findSimilarChunks(
            @Param("tenantId") String tenantId,
            @Param("corpusIds") List<String> corpusIds,
            @Param("queryVector") String queryVector,
            @Param("maxResults") int maxResults);

    /**
     * Update a single chunk's embedding. Used for incremental re-embedding
     * when the embedding model or dimensions change.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE document_chunks SET embedding = cast(:embedding AS vector) "
            + "WHERE id = :id AND tenant_id = :tenantId", nativeQuery = true)
    void updateEmbedding(@Param("id") String id,
                         @Param("tenantId") String tenantId,
                         @Param("embedding") String embedding);

    /**
     * Clear all embeddings for a file's chunks, preparing them for
     * re-encoding after a model change or re-ingestion.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE document_chunks SET embedding = NULL "
            + "WHERE file_id = :fileId AND tenant_id = :tenantId",
            nativeQuery = true)
    void clearEmbeddingsByFileId(@Param("fileId") String fileId,
                                 @Param("tenantId") String tenantId);
}
