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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class ConversationExportServiceTest {

    @Mock private PublicationAccess access;
    @Mock private MessageRepository messageRepository;

    private ConversationExportService exportService;

    @BeforeEach
    void setUp() {
        exportService = new ConversationExportService(messageRepository,
                new ChatProperties(0, 0, 0, 0, false, 0, 0, 0), access);
    }

    private ChatThread makeThread(String title, String modelId) {
        return new ChatThread("tenant-1", "user-1", title, null, modelId, null);
    }

    private ChatMessage makeMessage(String threadId, MessageRole role, String content, String modelId) {
        ChatMessage msg = new ChatMessage(threadId, "tenant-1", role, content, "text/plain");
        if (modelId != null) {
            msg.setModelId(modelId);
        }
        return msg;
    }

    @Test
    void readPermissionDoesNotAuthorizeExportOfBoundMaterial() {
        var thread = makeThread("Research", null);
        var reply = makeMessage(thread.getId(), MessageRole.ASSISTANT, "Private", null);
        String metadata = "{\"privateReferences\":{}}";
        reply.setMetadata(metadata);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(reply)));
        var refs = List.of(new PublicationAccess.Document("excerpt", "edition", 4));
        when(access.dependencies(metadata, null)).thenReturn(refs);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> exportService.exportAsMarkdown(thread))
                .isInstanceOf(ThreadNotFoundException.class);
        when(access.permitted("tenant-1", "user-1", null, refs)).thenReturn(true);
        assertThat(exportService.exportAsMarkdown(thread)).contains("Private");
    }

    @Test
    void exportsConversationWithTitleAndMessages() {
        ChatThread thread = makeThread("Test Chat", "gpt-4o");
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(
                        makeMessage(thread.getId(), MessageRole.USER, "Hello!", null),
                        makeMessage(thread.getId(), MessageRole.ASSISTANT, "Hi there!", "gpt-4o")
                ))));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).startsWith("# Test Chat");
        assertThat(result).contains("**Model:** gpt-4o");
        assertThat(result).contains("### User");
        assertThat(result).contains("Hello!");
        assertThat(result).contains("### Assistant (gpt-4o)");
        assertThat(result).contains("Hi there!");
    }

    @Test
    void usesUntitledForNullTitle() {
        ChatThread thread = makeThread(null, null);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of())));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).contains("# Untitled conversation");
    }

    @Test
    void skipsToolMessages() {
        ChatThread thread = makeThread("Chat", "model-1");
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(
                        makeMessage(thread.getId(), MessageRole.USER, "Search for X", null),
                        makeMessage(thread.getId(), MessageRole.TOOL, "{\"result\":\"found\"}", null),
                        makeMessage(thread.getId(), MessageRole.ASSISTANT, "Found it!", "model-1")
                ))));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).doesNotContain("### Tool");
        assertThat(result).doesNotContain("{\"result\"");
        assertThat(result).contains("### User");
        assertThat(result).contains("### Assistant");
    }

    @Test
    void skipsBlankContent() {
        ChatThread thread = makeThread("Chat", null);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(
                        makeMessage(thread.getId(), MessageRole.USER, "Hi", null),
                        makeMessage(thread.getId(), MessageRole.ASSISTANT, "", null),
                        makeMessage(thread.getId(), MessageRole.ASSISTANT, "Reply", null)
                ))));

        String result = exportService.exportAsMarkdown(thread);

        long assistantCount = result.lines()
                .filter(l -> l.contains("### Assistant"))
                .count();
        assertThat(assistantCount).isEqualTo(1);
    }

    @Test
    void modelLabelOnlyForAssistant() {
        ChatThread thread = makeThread("Chat", "model-1");
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(
                        makeMessage(thread.getId(), MessageRole.USER, "Hello", null)
                ))));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).contains("### User\n");
        assertThat(result).doesNotContain("### User (");
    }

    @Test
    void emptyConversation() {
        ChatThread thread = makeThread("Empty", null);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of())));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).contains("# Empty");
        assertThat(result).contains("---");
        assertThat(result).endsWith("\n");
    }

    @Test
    void usesAncestryChainWhenActiveHeadIsAvailable() {
        ChatThread thread = makeThread("Branched Chat", "model-1");
        ChatMessage user = makeMessage(thread.getId(), MessageRole.USER, "Branch Q", null);
        ChatMessage assistant = makeMessage(thread.getId(), MessageRole.ASSISTANT,
                "Branch A", "model-1");
        thread.setActiveHeadMessageId(assistant.getId());
        when(messageRepository.findAncestorChain(
                eq(thread.getId()), eq(assistant.getId()), eq(10_000)))
                .thenReturn(List.of(user, assistant));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).contains("# Branched Chat");
        assertThat(result).contains("Branch Q");
        assertThat(result).contains("Branch A");
    }

    @Test
    void endsWithNewline() {
        ChatThread thread = makeThread("Chat", null);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                        eq(thread.getId()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(
                        makeMessage(thread.getId(), MessageRole.USER, "Test", null)
                ))));

        String result = exportService.exportAsMarkdown(thread);

        assertThat(result).endsWith("\n");
        assertThat(result).doesNotEndWith("\n\n");
    }
}
