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
        @com.fasterxml.jackson.annotation.JsonIgnore InstructionOrigin origin,
        @com.fasterxml.jackson.annotation.JsonIgnore java.util.List<CanvasRange> canvas,
        @com.fasterxml.jackson.annotation.JsonIgnore java.util.List<String> instructionDefaults,
        @com.fasterxml.jackson.annotation.JsonIgnore java.util.List<ResponseProvenance.Document> dependencies
) {
    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name,
                        ai.evacortex.nyravio.corpus.DocumentEvidence evidence, InstructionOrigin origin,
                        java.util.List<CanvasRange> canvas, java.util.List<String> instructionDefaults) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, evidence, origin, canvas, instructionDefaults,
                java.util.List.of());
    }

    public MessageEntry withDependencies(java.util.List<ResponseProvenance.Document> documents) {
        return new MessageEntry(role, content, toolCallId, toolCalls, richToolContent, name, evidence, origin,
                canvas, instructionDefaults, documents);
    }

    /** Server-authored ranges in Unicode code points, never inferred from message text. */
    public record CanvasRange(String identifier, int version, int start, int end, int length, boolean historical) {
        public static String notice(int count, int total) {
            return "(truncated, nextOffset=" + count + ", total=" + total
                    + "). Obtain the missing source before revising.\n";
        }
    }

    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name,
                        ai.evacortex.nyravio.corpus.DocumentEvidence evidence, InstructionOrigin origin,
                        java.util.List<CanvasRange> canvas) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, evidence, origin, canvas, null);
    }

    public MessageEntry {
        dependencies = java.util.List.copyOf(dependencies);
        if (instructionDefaults != null) instructionDefaults = java.util.List.copyOf(instructionDefaults);
        canvas = canvas == null ? java.util.List.of() : java.util.List.copyOf(canvas);
    }

    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name,
                        ai.evacortex.nyravio.corpus.DocumentEvidence evidence, InstructionOrigin origin) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, evidence, origin, null);
    }

    public enum InstructionOrigin { PLATFORM, MEMORY, TOOL_EXCLUSIONS, CANVAS, CONTEXT_PRESSURE }

    public MessageEntry(LlmRole role, String content, String toolCallId, String toolCalls,
                        RichToolOutput richToolContent, String name,
                        ai.evacortex.nyravio.corpus.DocumentEvidence evidence) {
        this(role, content, toolCallId, toolCalls, richToolContent, name, evidence, null);
    }

    public MessageEntry withRole(LlmRole target) {
        return new MessageEntry(target, content, toolCallId, toolCalls, richToolContent, name, evidence, origin, canvas, instructionDefaults, dependencies);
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
