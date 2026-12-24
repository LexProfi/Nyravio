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
package ai.evacortex.nyravio.llm;

public record MessageEntry(
        LlmRole role,
        String content,
        String toolCallId,
        String toolCalls,
        RichToolOutput richToolContent,
        String name,
        ai.evacortex.nyravio.corpus.DocumentEvidence evidence,
        @com.fasterxml.jackson.annotation.JsonIgnore InstructionOrigin origin
) {
    public enum InstructionOrigin { PLATFORM, MEMORY, TOOL_EXCLUSIONS, CANVAS }

    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name,
                        ai.evacortex.nyravio.corpus.DocumentEvidence evidence) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, evidence, null);
    }

    public MessageEntry withRole(LlmRole target) {
        return new MessageEntry(target, content, toolCallId, toolCalls, richToolContent, name, evidence, origin);
    }

    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, null);
    }

    public MessageEntry(LlmRole role, String content,
                        String toolCallId, String toolCalls) {
        this(role, content, toolCallId, toolCalls, null, null);
    }

    public MessageEntry(LlmRole role, String content,
                        String toolCallId, String toolCalls,
                        RichToolOutput richToolContent) {
        this(role, content, toolCallId, toolCalls, richToolContent, null);
    }
}
