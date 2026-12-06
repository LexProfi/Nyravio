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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MemoryGroundingServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String THREAD_ID = "thread-1";
    private static final String MSG_ID = "msg-42";

    @Mock private MessageRepository messageRepository;
    @Mock private ThreadRepository threadRepository;

    private MemoryGroundingService service;

    @BeforeEach
    void setUp() {
        service = new MemoryGroundingService(messageRepository, threadRepository);
    }

    private ChatMessage userMessage() {
        return userMessage(false);
    }

    private ChatMessage userMessage(boolean truncated) {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        // Set id and truncated via reflection or use the mock approach
        // For simplicity, mock the repository to return properly configured messages
        return msg;
    }

    private ChatMessage makeMessage(MessageRole role, boolean truncated) {
        var msg = new ChatMessage(THREAD_ID, TENANT, role, "content", "text/plain");
        // ChatMessage truncated is a field set via constructor default (false)
        // For truncated=true, we need a way to set it
        return msg;
    }

    private ChatThread ownedThread() {
        return new ChatThread(TENANT, USER, null, null, null, null);
    }

    private ChatThread otherUserThread() {
        return new ChatThread(TENANT, "other-user", null, null, null, null);
    }

    @Test
    void nullMessageId_returnsSkipped() {
        var result = service.verifySource(null, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isNull();
        assertThat(result).isSameAs(MemoryGroundingService.GroundingResult.SKIPPED);
    }

    @Test
    void blankMessageId_returnsSkipped() {
        var result = service.verifySource("   ", TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isNull();
    }

    @Test
    void messageNotFound_returnsFailed() {
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.empty());

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo("source message not found");
    }

    @Test
    void wrongTenant_returnsFailed() {
        when(messageRepository.findByIdAndTenantId(MSG_ID, "other-tenant"))
                .thenReturn(Optional.empty());

        var result = service.verifySource(MSG_ID, "other-tenant", USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo("source message not found");
    }

    @Test
    void assistantRoleMessage_returnsValidWithAssistantRole() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.ASSISTANT,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
        assertThat(result.sourceMessageRole()).isEqualTo("assistant");
    }

    @Test
    void systemRoleMessage_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.SYSTEM,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo(
                "source message role not eligible for extraction");
    }

    @Test
    void toolRoleMessage_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.TOOL,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo(
                "source message role not eligible for extraction");
    }

    @Test
    void truncatedMessage_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "content", "text/plain");
        // Use reflection to set truncated=true since there's no public setter
        try {
            var field = ChatMessage.class.getDeclaredField("truncated");
            field.setAccessible(true);
            field.setBoolean(msg, true);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo("source message is on a truncated branch");
    }

    @Test
    void threadNotFound_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.empty());

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo("source message thread not found");
    }

    @Test
    void wrongThreadOwner_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(otherUserThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo(
                "source message belongs to a different user's conversation");
    }

    @Test
    void conversationMismatch_returnsFailed() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "content", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, "different-conv");

        assertThat(result.valid()).isFalse();
        assertThat(result.reason()).isEqualTo(
                "source message is from a different conversation");
    }

    @Test
    void validSource_returnsValid() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
    }

    @Test
    void nullConversationId_skipsThreadMatch() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
    }

    // ── Semantic content relevance: computeContentRelevance unit tests ──

    @Test
    void computeContentRelevance_highOverlap() {
        float relevance = MemoryGroundingService.computeContentRelevance(
                "User likes Python and machine learning",
                "I really like Python and machine learning is fun");

        assertThat(relevance)
                .isGreaterThanOrEqualTo(MemoryGroundingService.CONTENT_RELEVANCE_THRESHOLD);
    }

    @Test
    void computeContentRelevance_noOverlap() {
        float relevance = MemoryGroundingService.computeContentRelevance(
                "User is a database expert",
                "I really like Python and machine learning");

        assertThat(relevance).isEqualTo(0.0f);
    }

    @Test
    void computeContentRelevance_stopWordHeavyFact_normalizesCorrectly() {
        // fact: "The user is in the city" → meaningful tokens: {"city"}
        // source: "I am in Berlin city" → meaningful tokens: {"berlin", "city"}
        // overlap: "city" → 1/1 = 1.0
        float relevance = MemoryGroundingService.computeContentRelevance(
                "The user is in the city",
                "I am in Berlin city");

        assertThat(relevance).isEqualTo(1.0f);
    }

    @Test
    void computeContentRelevance_singleMeaningfulToken_matchesCorrectly() {
        // fact: "User prefers Python" → meaningful: {"prefers", "python"}
        // source: "I love Python programming" → meaningful: {"love", "python", "programming"}
        // overlap: "python" → 1/2 = 0.5
        float relevance = MemoryGroundingService.computeContentRelevance(
                "User prefers Python",
                "I love Python programming");

        assertThat(relevance).isEqualTo(0.5f);
    }

    @Test
    void computeContentRelevance_unicodeContent_handledCorrectly() {
        // Cyrillic tokens pass \p{L} and are not in the English stop-word set.
        float relevance = MemoryGroundingService.computeContentRelevance(
                "Пользователь знает Python",
                "Я работаю с Python каждый день");

        // "python" overlaps; "пользователь" and "знает" do not → 1/3 ≈ 0.33
        assertThat(relevance).isGreaterThan(0.0f);
        assertThat(relevance).isLessThan(MemoryGroundingService.CONTENT_RELEVANCE_THRESHOLD);
    }

    // ── Semantic content relevance: verifySource integration paths ──────

    @Test
    void verifySourceWithFactContent_returnsRelevanceScore() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I really like Python and machine learning", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID,
                "User likes Python and machine learning");

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
        assertThat(result.contentRelevance()).isNotNull();
        assertThat(result.contentRelevance())
                .isGreaterThanOrEqualTo(MemoryGroundingService.CONTENT_RELEVANCE_THRESHOLD);
    }

    @Test
    void verifySourceNullSourceContent_returnsNullRelevance() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                null, "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID,
                "User likes something");

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
        assertThat(result.contentRelevance()).isNull();
    }

    @Test
    void verifySourceNullFactContent_skipsSemanticCheck() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageId()).isEqualTo(MSG_ID);
        assertThat(result.contentRelevance()).isNull();
    }

    @Test
    void verifySource_capturesEditCountAsSourceMessageRevision() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        msg.setEditCount(7);
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageRevision()).isEqualTo(7);
    }

    @Test
    void verifySource_zeroEditCount_returnedAsRevision() {
        var msg = new ChatMessage(THREAD_ID, TENANT, MessageRole.USER,
                "I like Java", "text/plain");
        when(messageRepository.findByIdAndTenantId(MSG_ID, TENANT))
                .thenReturn(Optional.of(msg));
        when(threadRepository.findByIdAndTenantId(THREAD_ID, TENANT))
                .thenReturn(Optional.of(ownedThread()));

        var result = service.verifySource(MSG_ID, TENANT, USER, THREAD_ID, "Java");

        assertThat(result.valid()).isTrue();
        assertThat(result.sourceMessageRevision()).isEqualTo(0);
    }
}
