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
        MessageRole role, String content, String finishReason, Instant createdAt,
        List<SharedReactionResponse> reactions, List<Canvas> canvases
) {
    private static final java.util.regex.Pattern PRIVATE_CITATION = java.util.regex.Pattern.compile(
            "(?i)(?:/|%2f)api(?:/|%2f)(?:corpora(?:/|%2f)citations(?:/|%2f)[a-z0-9_.%-]*"
            + "|threads(?:/|%2f)[a-z0-9_%-]+(?:/|%2f)messages(?:/|%2f)[a-z0-9_%-]+(?:/|%2f)context)");

    static String publicText(String text) {
        if (text == null) return null;
        return PRIVATE_CITATION.matcher(text).replaceAll("")
                .replace("[Document source]()", "Document source");
    }

    SharedMessageResponse filtered() {
        return new SharedMessageResponse(role, publicText(content), finishReason, createdAt, reactions,
                canvases.stream().map(c -> new Canvas(publicText(c.title()), c.version(), publicText(c.content()))).toList());
    }

    public record Canvas(String title, int version, String content) {}
}
