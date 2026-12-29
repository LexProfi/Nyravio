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
import java.util.List;

public record MessageResponse(
        String id,
        String threadId,
        MessageRole role,
        String content,
        String contentType,
        String toolCalls,
        String toolCallId,
        String parentMessageId,
        Integer tokenCount,
        String modelId,
        String finishReason,
        String metadata,
        boolean activeGeneration,
        boolean truncated,
        boolean edited,
        int editCount,
        Instant createdAt,
        List<AttachmentInfo> attachments,
        List<ReactionResponse> reactions,
        FeedbackResponse feedback,
        List<String> siblingIds
) {
    public static MessageResponse from(ChatMessage message) {
        return from(message, List.of(), List.of(), null);
    }

    public static MessageResponse from(ChatMessage message,
                                        List<AttachmentInfo> attachments) {
        return from(message, attachments, List.of(), null);
    }

    public static MessageResponse from(ChatMessage message,
                                        List<AttachmentInfo> attachments,
                                        List<ReactionResponse> reactions,
                                        FeedbackResponse feedback) {
        return from(message, attachments, reactions, feedback, null);
    }

    static MessageResponse from(ChatMessage message, List<AttachmentInfo> attachments,
                                List<ReactionResponse> reactions, FeedbackResponse feedback,
                                List<String> siblingIds) {
        return new MessageResponse(
                message.getId(),
                message.getThreadId(),
                message.getRole(),
                message.getContent(),
                message.getContentType(),
                message.getToolCalls(),
                message.getToolCallId(),
                message.getParentMessageId(),
                message.getTokenCount(),
                message.getModelId(),
                message.getFinishReason(),
                ownerMetadata(message.getMetadata()),
                message.isActiveGeneration(),
                message.isTruncated(),
                message.isEdited(),
                message.getEditCount(),
                message.getCreatedAt(),
                attachments,
                reactions,
                feedback,
                siblingIds);
    }

    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();

    public static String ownerMetadata(String raw) {
        if (raw == null || !raw.contains("\"privateReferences\"")) return raw;
        var root = (tools.jackson.databind.node.ObjectNode) JSON.readTree(raw);
        root.remove("privateReferences");
        return JSON.writeValueAsString(root);
    }
}
