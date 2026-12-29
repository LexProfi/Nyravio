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

    @Query("""
            SELECT count(m) FROM ChatMessage m
            WHERE m.threadId = :threadId AND m.tenantId = :tenantId AND m.truncated = false
              AND (m.createdAt > :createdAt OR (m.createdAt = :createdAt AND m.id > :id))
            """)
    long countNewer(String threadId, String tenantId, java.time.Instant createdAt, String id);

    // Apply the same per-parent limit as the individual siblings endpoint.
    @Query(value = """
            SELECT parent_message_id, id FROM (
                SELECT m.parent_message_id, m.id,
                       row_number() OVER (PARTITION BY m.parent_message_id ORDER BY m.created_at, m.id) AS ord
                FROM chat_messages m
                JOIN (SELECT DISTINCT parent_message_id FROM chat_messages
                      WHERE thread_id = :threadId AND tenant_id = :tenantId AND id IN (:ids)) p
                  ON p.parent_message_id IS NOT DISTINCT FROM m.parent_message_id
                WHERE m.thread_id = :threadId AND m.tenant_id = :tenantId
            ) siblings WHERE ord <= 100 ORDER BY ord
            """, nativeQuery = true)
    List<Object[]> siblingIds(String threadId, String tenantId, Collection<String> ids);

    /** Query the live branch before applying pagination. */
    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId, Pageable pageable);

    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
            String threadId, Pageable pageable);

    @Query("""
            SELECT m FROM ChatMessage m
            WHERE m.threadId = :threadId AND m.tenantId = :tenantId AND m.truncated = false
              AND m.role IN :roles
              AND (m.toolCalls IS NULL OR length(trim(coalesce(m.content, ''))) > 0
                   OR EXISTS (SELECT a.id FROM Artifact a WHERE a.messageId = m.id)
                   OR EXISTS (SELECT t.id FROM MessageAttachment t WHERE t.id.messageId = m.id))
            """)
    Page<ChatMessage> sharedMessages(String threadId, String tenantId, Collection<MessageRole> roles,
                                     Pageable pageable);

    /** Returns the most recent non-truncated message in the thread. */
    Optional<ChatMessage> findFirstByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId);

    long countByThreadIdAndTenantId(String threadId, String tenantId);

    void deleteAllByThreadIdAndTenantId(String threadId, String tenantId);

    @Modifying
    @Query("DELETE FROM ChatMessage m WHERE m.threadId IN :threadIds AND m.tenantId = :tenantId")
    int deleteAllByThreadIdInAndTenantId(@Param("threadIds") Collection<String> threadIds,
                                         @Param("tenantId") String tenantId);

    boolean existsByThreadIdAndIdAndTruncatedFalse(String threadId, String id);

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

    /** Returns the most recent non-truncated message with the given role in the thread. */
    Optional<ChatMessage> findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId, MessageRole role);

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
     * Walks the ancestor chain from {@code headId} upward via
     * {@code parent_message_id}, returning up to {@code maxDepth} messages
     * ordered root-first (oldest ancestor → head).
     *
     * <p>Both PostgreSQL and H2 support {@code WITH RECURSIVE}.
     */
    @Query(value = """
            WITH RECURSIVE ancestor_chain(id, parent_message_id, depth) AS (
                SELECT m.id, m.parent_message_id, 0 FROM chat_messages m
                WHERE m.id = :headId AND m.thread_id = :threadId
                UNION ALL
                SELECT p.id, p.parent_message_id, ac.depth + 1
                FROM chat_messages p
                JOIN ancestor_chain ac ON p.id = ac.parent_message_id
                WHERE p.thread_id = :threadId AND ac.depth < :maxDepth
            )
            SELECT cm.* FROM chat_messages cm
            JOIN ancestor_chain ac ON cm.id = ac.id
            ORDER BY ac.depth DESC
            """, nativeQuery = true)
    List<ChatMessage> findAncestorChain(@Param("threadId") String threadId,
                                         @Param("headId") String headId,
                                         @Param("maxDepth") int maxDepth);

    /**
     * Cosine similarity search on message embeddings using pgvector.
     * Returns thread_id, similarity grouped by thread (best match per thread).
     * Only searches messages owned by the specified user via thread ownership.
     */
    @Query(value = """
            SELECT thread_id, title, project_id, updated_at, similarity, message_id, content
            FROM (
                SELECT DISTINCT ON (t.id)
                       t.id AS thread_id, m.id AS message_id, m.content,
                       t.title,
                       t.project_id,
                       t.updated_at,
                       1 - (m.embedding::vector <=> cast(:queryVector AS vector)) AS similarity
                FROM chat_messages m
                JOIN chat_threads t ON t.id = m.thread_id
                WHERE m.tenant_id = :tenantId
                  AND t.tenant_id = :tenantId
                  AND t.owner_id = :userId
                  AND m.embedding IS NOT NULL
                  AND m.role IN ('USER', 'ASSISTANT')
                  AND m.truncated = false
                  AND t.archived = false
                  AND (:projectId IS NULL OR t.project_id = :projectId)
                ORDER BY t.id, m.embedding::vector <=> cast(:queryVector AS vector), m.created_at, m.id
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
