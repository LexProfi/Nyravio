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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

@ExtendWith(MockitoExtension.class)
class SnippetGeneratorTest {

    private static final String THREAD_ID = "thread-1";
    private static final String TENANT_ID = "tenant-1";

    @Mock
    private MessageRepository messageRepository;

    private SnippetGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new SnippetGenerator(messageRepository);
    }

    @Test
    void matchFoundWindowCenteredOnFirstTerm() {
        String longContent = "a".repeat(100) + " keyword " + "b".repeat(150);
        ChatMessage msg = createMessage(MessageRole.USER, longContent);
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).contains("keyword");
        assertThat(snippet.length()).isLessThanOrEqualTo(202);
    }

    @Test
    void ellipsisPrefixWhenNotAtStart() {
        String longContent = "a".repeat(150) + " keyword " + "b".repeat(150);
        ChatMessage msg = createMessage(MessageRole.USER, longContent);
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).startsWith("\u2026");
    }

    @Test
    void ellipsisSuffixWhenNotAtEnd() {
        String longContent = "a".repeat(50) + " keyword " + "b".repeat(300);
        ChatMessage msg = createMessage(MessageRole.USER, longContent);
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).endsWith("\u2026");
    }

    @Test
    void shortMessageNoEllipsis() {
        ChatMessage msg = createMessage(MessageRole.USER, "short message keyword here");
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).isEqualTo("short message keyword here");
        assertThat(snippet).doesNotContain("\u2026");
    }

    @Test
    void noMatchFallbackToFirstMessage() {
        ChatMessage msg = createMessage(MessageRole.USER, "this has no matching terms at all");
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "zzzzz", 20, 200);

        assertThat(snippet).isEqualTo("this has no matching terms at all");
    }

    @Test
    void systemMessagesSkipped() {
        ChatMessage sys = createMessage(MessageRole.SYSTEM, "system prompt");
        ChatMessage user = createMessage(MessageRole.USER, "user message with keyword");
        mockMessages(List.of(sys, user));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).contains("keyword");
        assertThat(snippet).doesNotContain("system prompt");
    }

    @Test
    void allBlankMessagesReturnsEmpty() {
        ChatMessage blank = createMessage(MessageRole.USER, "   ");
        ChatMessage system = createMessage(MessageRole.SYSTEM, "you are a helper");
        mockMessages(List.of(system, blank));

        String snippet = generator.generate(THREAD_ID, "test", 20, 200);

        assertThat(snippet).isEmpty();
    }

    @Test
    void nullContentMessagesSkipped() {
        ChatMessage nullMsg = new ChatMessage(THREAD_ID, TENANT_ID,
                MessageRole.USER, null, "text/plain");
        ChatMessage valid = createMessage(MessageRole.USER, "valid content with keyword");
        mockMessages(List.of(nullMsg, valid));

        String snippet = generator.generate(THREAD_ID, "keyword", 20, 200);

        assertThat(snippet).contains("keyword");
    }

    @Test
    void multiTermQueryNoMatchesFallsBack() {
        ChatMessage msg = createMessage(MessageRole.USER,
                "This message has no matching words");
        mockMessages(List.of(msg));

        String snippet = generator.generate(THREAD_ID, "alpha beta gamma", 20, 200);

        assertThat(snippet).isEqualTo("This message has no matching words");
    }

    private ChatMessage createMessage(MessageRole role, String content) {
        return new ChatMessage(THREAD_ID, TENANT_ID, role, content, "text/plain");
    }

    private void mockMessages(List<ChatMessage> messages) {
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(eq(THREAD_ID), any()))
                .thenReturn(new PageImpl<>(messages));
    }
}
