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
package ai.evacortex.nyravio.memory;

/**
 * Sealed command discriminating the two paths through which a fact
 * enters the system: tool-dispatched extraction vs direct user input.
 * Each variant carries the minimum context needed to establish
 * provenance, authorization, and deduplication scope.
 */
public sealed interface StoreFactCommand {

    String tenantId();
    String userId();
    String content();
    String category();
    String projectId();
    Double confidence();
    ExtractionMethod extractionMethod();
    OriginAuthor originAuthor();

    /**
     * Tool-dispatched remember call. Carries the conversation and message
     * context required for grounding verification and provenance recording.
     */
    record ToolRemember(
            String tenantId,
            String userId,
            String content,
            String category,
            String conversationId,
            String projectId,
            Double confidence,
            OriginAuthor originAuthor,
            String sourceMessageId,
            Integer sourceMessageRevision,
            FactRelation relation,
            String relationTarget,
            String operationId
    ) implements StoreFactCommand {
        ToolRemember asInference() {
            return new ToolRemember(tenantId, userId, content, category, conversationId, projectId, confidence,
                    OriginAuthor.ASSISTANT, sourceMessageId, sourceMessageRevision, relation, relationTarget, operationId);
        }

        @Override
        public ExtractionMethod extractionMethod() {
            return ExtractionMethod.TOOL_EXTRACTION;
        }
    }

    /**
     * Direct user input via management UI or API. No grounding required;
     * the user is the authoritative source.
     */
    record UserDirect(
            String tenantId,
            String userId,
            String content,
            String category,
            String projectId,
            Double confidence,
            String singleValueKey,
            boolean persistentPreference
    ) implements StoreFactCommand {
        public UserDirect(String tenantId, String userId, String content, String category,
                          String projectId, Double confidence, String singleValueKey) {
            this(tenantId, userId, content, category, projectId, confidence, singleValueKey, false);
        }

        public UserDirect(String tenantId, String userId, String content, String category,
                          String projectId, Double confidence) {
            this(tenantId, userId, content, category, projectId, confidence, null);
        }

        @Override
        public ExtractionMethod extractionMethod() {
            return ExtractionMethod.USER_DIRECT;
        }

        @Override
        public OriginAuthor originAuthor() {
            return OriginAuthor.USER;
        }
    }
}
