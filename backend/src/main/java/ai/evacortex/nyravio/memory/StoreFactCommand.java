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

public sealed interface StoreFactCommand {

    String tenantId();
    String userId();
    String content();
    String category();
    String conversationId();
    String projectId();
    Double confidence();

    OriginAuthor originAuthor();
    ExtractionMethod extractionMethod();
    String sourceReference();
    String sourceMessageId();
    String sourceConversationId();

    default String originHint() { return null; }
    default FactRelation relation() { return null; }
    default java.util.List<String> dispatchedFactIds() {
        return java.util.List.of();
    }
    default String toolCallId() { return null; }
    default Integer sourceMessageRevision() { return null; }
    default java.time.Instant reservedAt() { return null; }
    default String reservationId() { return null; }
    default java.time.Instant identityExpiresAt() { return null; }

    record ToolRemember(
            String tenantId, String userId, String content, String category,
            String conversationId, String projectId, Double confidence,
            OriginAuthor originAuthor, String originHint, FactRelation relation,
            java.util.List<String> dispatchedFactIds,
            String sourceReference, String sourceMessageId,
            String sourceConversationId,
            String toolCallId,
            Integer sourceMessageRevision,
            java.time.Instant reservedAt,
            String reservationId,
            java.time.Instant identityExpiresAt
    ) implements StoreFactCommand {
        public ToolRemember {
            if (originAuthor != OriginAuthor.USER
                    && originAuthor != OriginAuthor.ASSISTANT) {
                throw new IllegalArgumentException(
                        "Tool remember origin must be USER or ASSISTANT, got: "
                                + originAuthor);
            }
        }

        @Override
        public ExtractionMethod extractionMethod() {
            return ExtractionMethod.TOOL_EXTRACTION;
        }
    }

    record UserDirect(
            String tenantId, String userId, String content, String category,
            String projectId
    ) implements StoreFactCommand {
        @Override public String conversationId() { return null; }
        @Override public Double confidence() { return null; }
        @Override public OriginAuthor originAuthor() { return OriginAuthor.USER; }
        @Override public ExtractionMethod extractionMethod() {
            return ExtractionMethod.USER_DIRECT;
        }
        @Override public String sourceReference() { return null; }
        @Override public String sourceMessageId() { return null; }
        @Override public String sourceConversationId() { return null; }
    }
}
