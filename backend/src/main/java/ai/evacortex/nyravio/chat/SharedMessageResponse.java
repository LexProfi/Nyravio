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

/**
 * Public projection of a shared message — excludes toolCalls, toolCallId,
 * metadata and modelId to prevent leaking internal execution details
 * through the unauthenticated share endpoint.
 */
public record SharedMessageResponse(
        String id,
        String threadId,
        MessageRole role,
        String content,
        String contentType,
        String parentMessageId,
        Integer tokenCount,
        String finishReason,
        boolean truncated,
        boolean edited,
        int editCount,
        Instant createdAt,
        List<AttachmentInfo> attachments,
        List<SharedReactionResponse> reactions,
        Void feedback
) {
    private static final java.util.regex.Pattern PRIVATE_CITATION = java.util.regex.Pattern.compile(
            "(?i)(?:/|%2f)api(?:/|%2f)corpora(?:/|%2f)citations(?:/|%2f)[a-z0-9_.%-]*");

    static String publicText(String text) {
        if (text == null) return null;
        return PRIVATE_CITATION.matcher(text).replaceAll("")
                .replace("[Document source]()", "Document source");
    }

    public static SharedMessageResponse from(ChatMessage message,
                                              List<AttachmentInfo> attachmentList,
                                              List<ReactionResponse> reactions) {
        return new SharedMessageResponse(
                message.getId(),
                message.getThreadId(),
                message.getRole(),
                publicText(message.getContent()),
                message.getContentType(),
                message.getParentMessageId(),
                message.getTokenCount(),
                message.getFinishReason(),
                message.isTruncated(),
                message.isEdited(),
                message.getEditCount(),
                message.getCreatedAt(),
                attachmentList != null ? attachmentList : List.of(),
                reactions.stream().map(r -> new SharedReactionResponse(r.emoji())).toList(),
                null);
    }
}
