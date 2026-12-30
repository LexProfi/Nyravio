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

final class ConversationRanking {
    private ConversationRanking() {}

    // Preserve the maximum thread score independently of the visible preview.
    // Only strategy-owned SQL fragments are interpolated. User values are bound.
    static String sql(String score, String match, String condition, String projectId) {
        return """
                WITH candidates AS (
                    SELECT ct.id, ct.title, ct.project_id, ct.updated_at,
                           cm.id AS candidate_id, cm.created_at,
                           %s AS relevance,
                           CASE WHEN %s THEN 1 ELSE 0 END AS matched
                    FROM chat_threads ct JOIN chat_messages cm ON cm.thread_id = ct.id
                    WHERE ct.tenant_id = :tenantId AND cm.tenant_id = :tenantId
                      AND ct.owner_id = :userId AND ct.archived = false
                      %s
                      AND cm.truncated = false AND cm.role IN ('USER', 'ASSISTANT')
                      AND (%s) %s
                ), ranked AS (
                    SELECT candidates.*,
                           MAX(relevance) OVER (PARTITION BY id) AS score,
                           ROW_NUMBER() OVER (PARTITION BY id ORDER BY matched DESC,
                               relevance DESC, created_at, candidate_id) AS hit_number
                    FROM candidates
                )
                SELECT r.id, r.title, r.project_id, r.updated_at, r.score,
                       CASE WHEN matched = 1 THEN candidate_id END, m.content
                FROM ranked r JOIN chat_messages m ON m.id = r.candidate_id
                WHERE hit_number = 1
                ORDER BY score DESC, r.id
                LIMIT :lim
                """.formatted(score, match, ai.evacortex.nyravio.chat.ThreadRepository.SEARCH_SCOPE,
                        condition, projectId == null ? "" : "AND ct.project_id = :projectId");
    }
}
