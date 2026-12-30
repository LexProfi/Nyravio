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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
class FallbackKeywordSearchStrategy implements KeywordSearchStrategy {

    private static final int MAX_KEYWORD_TERMS = 20;

    private final EntityManager entityManager;

    FallbackKeywordSearchStrategy(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<KeywordHit> searchConversations(String tenantId, String userId,
                                                String query, String projectId,
                                                int limit) {
        String[] terms = query.strip().split("\\s+");
        if (terms.length == 0) {
            return List.of();
        }
        if (terms.length > MAX_KEYWORD_TERMS) {
            terms = Arrays.copyOf(terms, MAX_KEYWORD_TERMS);
        }

        var matches = new java.util.StringJoiner(" OR ");
        var conditions = new java.util.StringJoiner(" OR ");
        var scores = new java.util.StringJoiner(" + ");
        for (int i = 0; i < terms.length; i++) {
            String like = " LIKE :term" + i + " ESCAPE '\\'";
            String content = "LOWER(cm.content)" + like;
            String either = content + " OR LOWER(ct.title)" + like;
            matches.add(content);
            conditions.add(either);
            scores.add("CASE WHEN " + either + " THEN 1 ELSE 0 END");
        }
        String match = matches.toString();
        String condition = conditions.toString();
        String score = scores.toString();
        String querySql = ConversationRanking.sql(score, match, condition, projectId);
        Query nativeQuery = entityManager.createNativeQuery(querySql);
        nativeQuery.setParameter("tenantId", tenantId);
        nativeQuery.setParameter("userId", userId);
        nativeQuery.setParameter("lim", limit);

        for (int i = 0; i < terms.length; i++) {
            nativeQuery.setParameter("term" + i,
                    "%" + escapeLike(terms[i]) + "%");
        }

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
                    ((Number) row[4]).doubleValue(), (String) row[5], (String) row[6]));
        }
        return results;
    }

    @Override
    public List<ThreadMessageMatch> searchWithinThread(String tenantId, String userId,
                                                       String threadId, String query,
                                                       int limit) {
        String[] terms = query.strip().split("\\s+");
        if (terms.length == 0) {
            return List.of();
        }
        if (terms.length > MAX_KEYWORD_TERMS) {
            terms = Arrays.copyOf(terms, MAX_KEYWORD_TERMS);
        }

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT cm.id, cm.content, cm.created_at ");
        sql.append("FROM chat_messages cm ");
        sql.append("JOIN chat_threads ct ON ct.id = cm.thread_id ");
        sql.append("WHERE cm.thread_id = :threadId ");
        sql.append("AND ct.tenant_id = :tenantId ");
        sql.append("AND ct.owner_id = :userId ").append(ai.evacortex.nyravio.chat.ThreadRepository.SEARCH_SCOPE);
        sql.append("AND (");
        for (int i = 0; i < terms.length; i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("LOWER(cm.content) LIKE :term").append(i).append(" ESCAPE '\\'");
        }
        sql.append(") ");
        sql.append("ORDER BY cm.created_at ASC ");
        sql.append("LIMIT :lim");

        Query nativeQuery = entityManager.createNativeQuery(sql.toString());
        nativeQuery.setParameter("threadId", threadId);
        nativeQuery.setParameter("tenantId", tenantId);
        nativeQuery.setParameter("userId", userId);
        nativeQuery.setParameter("lim", limit);

        for (int i = 0; i < terms.length; i++) {
            nativeQuery.setParameter("term" + i,
                    "%" + escapeLike(terms[i]) + "%");
        }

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

    private static String escapeLike(String term) {
        return term.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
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
