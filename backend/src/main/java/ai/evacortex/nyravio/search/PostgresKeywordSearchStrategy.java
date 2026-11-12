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
package ai.evacortex.nyravio.search;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
class PostgresKeywordSearchStrategy implements KeywordSearchStrategy {

    private final EntityManager entityManager;

    PostgresKeywordSearchStrategy(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<KeywordHit> searchConversations(String tenantId, String userId,
                                                String query, String projectId,
                                                int limit) {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ct.id, ct.title, ct.project_id, ct.updated_at, ");
        sql.append("MAX(GREATEST(");
        sql.append("ts_rank(cm.search_vector, plainto_tsquery('english', :query)), ");
        sql.append("ts_rank(cm.search_vector, plainto_tsquery('simple', :query)), ");
        sql.append("ts_rank(ct.search_vector, plainto_tsquery('english', :query)), ");
        sql.append("ts_rank(ct.search_vector, plainto_tsquery('simple', :query))");
        sql.append(")) AS relevance ");
        sql.append("FROM chat_threads ct ");
        sql.append("JOIN chat_messages cm ON cm.thread_id = ct.id ");
        sql.append("WHERE ct.tenant_id = :tenantId ");
        sql.append("AND ct.owner_id = :userId ");
        sql.append("AND ct.archived = false ");
        sql.append("AND (cm.search_vector @@ (plainto_tsquery('english', :query) ");
        sql.append("|| plainto_tsquery('simple', :query)) ");
        sql.append("OR ct.search_vector @@ (plainto_tsquery('english', :query) ");
        sql.append("|| plainto_tsquery('simple', :query))) ");

        if (projectId != null) {
            sql.append("AND ct.project_id = :projectId ");
        }

        sql.append("GROUP BY ct.id, ct.title, ct.project_id, ct.updated_at ");
        sql.append("ORDER BY relevance DESC ");
        sql.append("LIMIT :limit");

        Query nativeQuery = entityManager.createNativeQuery(sql.toString());
        nativeQuery.setParameter("tenantId", tenantId);
        nativeQuery.setParameter("userId", userId);
        nativeQuery.setParameter("query", query);
        nativeQuery.setParameter("limit", limit);

        if (projectId != null) {
            nativeQuery.setParameter("projectId", projectId);
        }

        @SuppressWarnings("unchecked")
        List<Object[]> rows = nativeQuery.getResultList();

        List<KeywordHit> results = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            results.add(new KeywordHit(
                    (String) row[0],
                    (String) row[1],
                    (String) row[2],
                    toInstant(row[3]),
                    ((Number) row[4]).doubleValue()));
        }
        return results;
    }

    @Override
    public List<ThreadMessageMatch> searchWithinThread(String tenantId, String userId,
                                                       String threadId, String query,
                                                       int limit) {
        String sql = "SELECT cm.id, cm.content, cm.created_at "
                + "FROM chat_messages cm "
                + "JOIN chat_threads ct ON ct.id = cm.thread_id "
                + "WHERE cm.thread_id = :threadId "
                + "AND ct.tenant_id = :tenantId "
                + "AND ct.owner_id = :userId "
                + "AND cm.search_vector @@ (plainto_tsquery('english', :query) "
                + "|| plainto_tsquery('simple', :query)) "
                + "ORDER BY cm.created_at ASC "
                + "LIMIT :limit";

        Query nativeQuery = entityManager.createNativeQuery(sql);
        nativeQuery.setParameter("threadId", threadId);
        nativeQuery.setParameter("tenantId", tenantId);
        nativeQuery.setParameter("userId", userId);
        nativeQuery.setParameter("query", query);
        nativeQuery.setParameter("limit", limit);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = nativeQuery.getResultList();

        List<ThreadMessageMatch> results = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            String content = (String) row[1];
            String snippet = content != null && content.length() > 200
                    ? content.substring(0, 200) + "\u2026" : content;
            results.add(new ThreadMessageMatch(
                    (String) row[0],
                    snippet,
                    toInstant(row[2])));
        }
        return results;
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        return null;
    }
}
