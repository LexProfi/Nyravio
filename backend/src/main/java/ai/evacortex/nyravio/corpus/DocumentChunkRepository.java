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
        String getUploader();
        String getEmbeddingSpaceKey();
        String getExtractionVersion();
        Integer getSourceCodePointOffset();
    }

    @Query("""
            SELECT c.id AS chunkId, c.corpusId AS corpusId, c.fileId AS fileId,
                   c.chunkIndex AS chunkIndex, c.textContent AS textContent,
                   f.originalFilename AS fileName, f.ownerId AS uploader, c.extractionVersion AS extractionVersion,
                   c.sourceCodePointOffset AS sourceCodePointOffset,
                   CASE WHEN c.embedding IS NOT NULL THEN c.embeddingSpaceKey ELSE null END AS embeddingSpaceKey
            FROM DocumentChunk c
            JOIN FileUpload f ON f.id = c.fileId AND f.tenantId = c.tenantId
                AND f.corpusId = c.corpusId
            WHERE c.tenantId = :tenantId AND c.id IN :chunkIds
                AND f.status = ai.evacortex.nyravio.upload.FileUploadStatus.READY
                AND f.ingestionStatus IN ('INDEXED', 'PARTIALLY_INDEXED')
            """)
    List<LiveChunk> findLiveChunks(@Param("tenantId") String tenantId,
                                  @Param("chunkIds") Collection<String> chunkIds);

    @Query("""
            SELECT c.id FROM DocumentChunk c
            WHERE c.tenantId = :tenantId AND c.corpusId = :corpusId AND c.fileId = :fileId
                AND c.extractionVersion = :version AND c.sourceCodePointOffset = :start
            ORDER BY c.id
            """)
    List<String> findCitationChunkIds(String tenantId, String corpusId, String fileId,
                                     String version, int start, Pageable pageable);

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

    String LIVE_DOCUMENTS = """
            JOIN file_uploads f ON f.id = dc.file_id AND f.tenant_id = dc.tenant_id
                AND f.corpus_id = dc.corpus_id AND f.status = 'READY'
                AND f.ingestion_status IN ('INDEXED', 'PARTIALLY_INDEXED')
            JOIN corpora co ON co.id = dc.corpus_id AND co.tenant_id = dc.tenant_id AND co.enabled = true
            WHERE dc.tenant_id = :tenantId AND dc.corpus_id IN (:corpusIds)
            """;

    @Query(value = """
            SELECT dc.id, dc.file_id, dc.corpus_id, dc.chunk_index,
                   (2 - (dc.embedding <=> cast(:queryVector AS vector))) / 2 AS similarity
            FROM document_chunks dc
            """ + LIVE_DOCUMENTS + """
              AND dc.embedding IS NOT NULL
              AND dc.embedding_space_key = :spaceKey
            ORDER BY dc.embedding <=> cast(:queryVector AS vector),
                     dc.file_id, dc.chunk_index, dc.id
            LIMIT :maxResults
            """, nativeQuery = true)
    List<Object[]> findSimilarChunks(@Param("tenantId") String tenantId,
                                     @Param("corpusIds") List<String> corpusIds,
                                     @Param("queryVector") String queryVector,
                                     @Param("spaceKey") String spaceKey,
                                     @Param("maxResults") int maxResults);

    @Query(value = """
            SELECT dc.id, dc.file_id, dc.corpus_id, dc.chunk_index, NULL
            FROM document_chunks dc
            """ + LIVE_DOCUMENTS + """
              AND to_tsvector('simple', dc.text_content) @@ websearch_to_tsquery('simple', :terms)
            ORDER BY ts_rank(to_tsvector('simple', dc.text_content), websearch_to_tsquery('simple', :terms))
                     DESC, dc.file_id, dc.chunk_index, dc.id
            LIMIT :maxResults
            """, nativeQuery = true)
    List<Object[]> findLexicalPostgres(@Param("tenantId") String tenantId,
                                      @Param("corpusIds") List<String> corpusIds,
                                      @Param("terms") String terms,
                                      @Param("maxResults") int maxResults);

    String ELIGIBLE_CHUNKS = """
            FROM DocumentChunk c
            JOIN FileUpload f ON f.id = c.fileId AND f.tenantId = c.tenantId
                AND f.corpusId = c.corpusId
            JOIN Corpus co ON co.id = c.corpusId AND co.tenantId = c.tenantId
            WHERE c.tenantId = :tenantId AND c.corpusId IN :corpusIds AND co.enabled = true
                AND f.status = ai.evacortex.nyravio.upload.FileUploadStatus.READY
                AND f.ingestionStatus IN ('INDEXED', 'PARTIALLY_INDEXED')
            """;

    @Query("SELECT c.id " + ELIGIBLE_CHUNKS + """
            AND c.embedding IS NOT NULL AND c.embeddingSpaceKey = :spaceKey
            """)
    List<String> findCompatibleChunk(@Param("tenantId") String tenantId,
                                     @Param("corpusIds") List<String> corpusIds,
                                     @Param("spaceKey") String spaceKey, Pageable pageable);

    @Query("SELECT c.id, c.fileId, c.corpusId, c.chunkIndex, c.textContent " + ELIGIBLE_CHUNKS + """
            ORDER BY c.fileId, c.chunkIndex, c.id
            """)
    List<Object[]> findLexicalWindow(@Param("tenantId") String tenantId,
                                     @Param("corpusIds") List<String> corpusIds, Pageable pageable);

    /**
     * Update a single chunk's embedding. Used for incremental re-embedding
     * when the embedding model or dimensions change.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE document_chunks SET embedding = cast(:embedding AS vector), embedding_space_key = NULL "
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
