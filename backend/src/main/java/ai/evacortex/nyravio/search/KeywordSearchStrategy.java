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

import java.time.Instant;
import java.util.List;

public interface KeywordSearchStrategy {

    List<KeywordHit> searchConversations(String tenantId, String userId,
                                         String query, String projectId,
                                         int limit);

    List<ThreadMessageMatch> searchWithinThread(String tenantId, String userId,
                                                String threadId, String query,
                                                int limit);

    record KeywordHit(String threadId, String title, String projectId,
                      Instant updatedAt, double relevance, String messageId, String content) {
        public KeywordHit(String threadId, String title, String projectId, Instant updatedAt, double relevance) {
            this(threadId, title, projectId, updatedAt, relevance, null, null);
        }
    }
}
