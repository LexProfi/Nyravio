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
package ai.evacortex.nyravio.chat;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface MessageRepository extends JpaRepository<ChatMessage, String> {

    Page<ChatMessage> findAllByThreadIdOrderByCreatedAtAsc(String threadId, Pageable pageable);

    Page<ChatMessage> findAllByThreadIdOrderByCreatedAtDesc(String threadId, Pageable pageable);

    /** Query the live branch before applying pagination. */
    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId, Pageable pageable);

    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
            String threadId, Pageable pageable);

    /** Shared/public access — returns only messages with the specified roles. */
    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseAndRoleInOrderByCreatedAtAscIdAsc(
            String threadId, Collection<MessageRole> roles, Pageable pageable);

    /** Shared/public access (newest-first) — returns only messages with the specified roles. */
    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseAndRoleInOrderByCreatedAtDescIdDesc(
            String threadId, Collection<MessageRole> roles, Pageable pageable);

    /** Returns the most recent non-truncated message in the thread. */
    Optional<ChatMessage> findFirstByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId);

    long countByThreadIdAndTenantId(String threadId, String tenantId);

    void deleteAllByThreadId(String threadId);

    @Modifying
    @Query("DELETE FROM ChatMessage m WHERE m.threadId IN :threadIds")
    int deleteAllByThreadIdIn(@Param("threadIds") Collection<String> threadIds);

    Optional<ChatMessage> findByIdAndThreadId(String id, String threadId);

    List<ChatMessage> findAllByThreadIdAndParentMessageIdOrderByCreatedAtAsc(
            String threadId, String parentMessageId, Pageable pageable);

    /** Returns the most recent child of a given parent message in the thread. */
    Optional<ChatMessage> findFirstByThreadIdAndParentMessageIdOrderByCreatedAtDescIdDesc(
            String threadId, String parentMessageId);

    /**
     * Returns the preferred child for branch walk-down: non-truncated children
     * are preferred (current active branch), then most recent by createdAt.
     * This avoids the nondeterministic UUID string tiebreaker.
     */
    @Query("SELECT m FROM ChatMessage m WHERE m.threadId = :threadId "
            + "AND m.parentMessageId = :parentId "
            + "ORDER BY m.truncated ASC, m.createdAt DESC")
    List<ChatMessage> findChildrenPreferringActive(
            @Param("threadId") String threadId,
            @Param("parentId") String parentId,
            Pageable pageable);

    @Query("SELECT m FROM ChatMessage m WHERE m.threadId = :threadId "
            + "AND m.parentMessageId IS NULL ORDER BY m.createdAt ASC")
    List<ChatMessage> findRootMessagesByThreadId(
            @Param("threadId") String threadId, Pageable pageable);

    @Transactional
    @Modifying
    @Query("UPDATE ChatMessage m SET m.activeGeneration = false "
            + "WHERE m.threadId = :threadId AND m.tenantId = :tenantId")
    int clearActiveGenerations(String threadId, String tenantId);

    Optional<ChatMessage> findByIdAndTenantId(String id, String tenantId);

    /**
     * Bulk-truncate all non-truncated messages in a thread that come
     * chronologically after the given (createdAt, id) cursor.
     * Avoids loading the full message list into memory.
     */
    @Transactional
    @Modifying
    @Query("UPDATE ChatMessage m SET m.truncated = true "
            + "WHERE m.threadId = :threadId AND m.truncated = false "
            + "AND (m.createdAt > :afterTime "
            + "    OR (m.createdAt = :afterTime AND m.id > :afterId))")
    int truncateMessagesAfter(@Param("threadId") String threadId,
                              @Param("afterTime") Instant afterTime,
                              @Param("afterId") String afterId);

    /**
     * Bulk un-truncate messages by ID within a single thread.
     * Used to restore a previously inactive branch.
     */
    @Transactional
    @Modifying
    @Query("UPDATE ChatMessage m SET m.truncated = false "
            + "WHERE m.threadId = :threadId AND m.id IN :ids")
    int untruncateMessages(@Param("threadId") String threadId,
                           @Param("ids") Collection<String> ids);

    /**
     * Targeted embedding update — avoids full JPA merge on a potentially
     * detached entity. Safe to call from async embedding threads.
     */
    @Transactional
    @Modifying
    @Query("UPDATE ChatMessage m SET m.embedding = :embedding WHERE m.id = :id")
    int updateEmbedding(@Param("id") String id,
                        @Param("embedding") String embedding);

    @Transactional
    @Modifying
    @Query("UPDATE ChatMessage m SET m.embedding = :embedding "
            + "WHERE m.id = :id AND m.tenantId = :tenantId "
            + "AND m.editCount = :expectedEditCount")
    int updateEmbeddingIfCurrent(@Param("id") String id,
                                  @Param("tenantId") String tenantId,
                                  @Param("embedding") String embedding,
                                  @Param("expectedEditCount") int expectedEditCount);

    /**
     * Cosine similarity search on message embeddings using pgvector.
     * Returns thread_id, similarity grouped by thread (best match per thread).
     * Only searches messages owned by the specified user via thread ownership.
     */
    @Query(value = """
            SELECT thread_id, title, project_id, updated_at, similarity
            FROM (
                SELECT DISTINCT ON (t.id)
                       t.id AS thread_id,
                       t.title,
                       t.project_id,
                       t.updated_at,
                       1 - (m.embedding <=> cast(:queryVector AS vector)) AS similarity
                FROM chat_messages m
                JOIN chat_threads t ON t.id = m.thread_id
                WHERE m.tenant_id = :tenantId
                  AND t.tenant_id = :tenantId
                  AND t.owner_id = :userId
                  AND m.embedding IS NOT NULL
                  AND m.truncated = false
                  AND t.archived = false
                  AND (:projectId IS NULL OR t.project_id = :projectId)
                ORDER BY t.id, m.embedding <=> cast(:queryVector AS vector)
            ) sub
            ORDER BY similarity DESC
            LIMIT :maxResults
            """, nativeQuery = true)
    List<Object[]> findSimilarMessageThreads(
            @Param("tenantId") String tenantId,
            @Param("userId") String userId,
            @Param("queryVector") String queryVector,
            @Param("projectId") String projectId,
            @Param("maxResults") int maxResults);
}
