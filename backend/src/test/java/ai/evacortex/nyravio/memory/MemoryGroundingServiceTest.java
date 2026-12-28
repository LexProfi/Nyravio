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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.memory.MemoryGroundingService.GroundingResult;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MemoryGroundingServiceTest {

    private static final String TENANT = "tenant-1";
    private static final String USER = "user-1";
    private static final String CONVERSATION = "conv-1";
    private static final String MESSAGE_ID = "msg-1";

    private MessageRepository messageRepository;
    private ThreadRepository threadRepository;
    private MemoryGroundingService service;

    @BeforeEach
    void setUp() {
        messageRepository = mock(MessageRepository.class);
        threadRepository = mock(ThreadRepository.class);
        service = new MemoryGroundingService(messageRepository, threadRepository);
    }

    // ── verifySource ────────────────────────────────────────────────

    @Nested
    class VerifySource {

        @Test
        void nullSourceMessageIdReturnsSkipped() {
            GroundingResult result = service.verifySource(
                    null, TENANT, USER, CONVERSATION, "direct", 1);

            assertThat(result.valid()).isTrue();
            assertThat(result.reason()).isEqualTo("no_source_reference");
            assertThat(result.sourceMessageId()).isNull();
        }

        @Test
        void blankSourceMessageIdReturnsSkipped() {
            GroundingResult result = service.verifySource(
                    "   ", TENANT, USER, CONVERSATION, "direct", 1);

            assertThat(result.valid()).isTrue();
            assertThat(result.reason()).isEqualTo("no_source_reference");
        }

        @Test
        void messageNotFoundReturnsFailure() {
            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.empty());

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_message_not_found");
        }

        @Test
        void truncatedMessageReturnsFailure() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, true, 0);
            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_message_truncated");
        }

        @Test
        void wrongConversationReturnsFailure() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, "other-conv",
                    MessageRole.USER, false, 0);
            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_message_wrong_conversation");
        }

        @Test
        void threadNotFoundReturnsFailure() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 0);
            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.empty());

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_thread_not_found");
        }

        @Test
        void wrongOwnerReturnsFailure() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 0);
            ChatThread thread = stubThread("other-user");

            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_thread_wrong_owner");
        }

        @Test
        void revisionMismatchReturnsFailure() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 3);
            ChatThread thread = stubThread(USER);

            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", 1);

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_message_revision_mismatch");
        }

        @Test
        void validUserMessageWithDirectOriginResolvesToUser() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 2);
            ChatThread thread = stubThread(USER);

            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", 2);

            assertThat(result.valid()).isTrue();
            assertThat(result.reason()).isNull();
            assertThat(result.sourceMessageId()).isEqualTo(MESSAGE_ID);
            assertThat(result.resolvedOriginAuthor()).isEqualTo(OriginAuthor.USER);
            assertThat(result.sourceMessageRevision()).isEqualTo(2);
        }

        @Test
        void validUserMessageWithInferredOriginResolvesToAssistant() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 0);
            ChatThread thread = stubThread(USER);

            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "inferred", null);

            assertThat(result.valid()).isTrue();
            assertThat(result.resolvedOriginAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        }

        @Test
        void assistantMessageAlwaysResolvesToAssistantRegardlessOfHint() {
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.ASSISTANT, false, 0);
            ChatThread thread = stubThread(USER);

            when(messageRepository.findByIdAndTenantId(MESSAGE_ID, TENANT))
                    .thenReturn(Optional.of(message));
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            // Hint says "direct" (user), but assistant-role overrides to ASSISTANT
            GroundingResult result = service.verifySource(
                    MESSAGE_ID, TENANT, USER, CONVERSATION, "direct", null);

            assertThat(result.valid()).isTrue();
            assertThat(result.resolvedOriginAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        }
    }

    // ── verifyConversationSource ────────────────────────────────────

    @Nested
    class VerifyConversationSource {

        @Test
        void nullConversationIdReturnsFailure() {
            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, null, "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("no_conversation_context");
        }

        @Test
        void blankConversationIdReturnsFailure() {
            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, "  ", "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("no_conversation_context");
        }

        @Test
        void conversationNotFoundReturnsFailure() {
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.empty());

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_not_found");
        }

        @Test
        void wrongOwnerReturnsFailure() {
            ChatThread thread = stubThread("other-user");
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("conversation_wrong_owner");
        }

        @Test
        void noUserMessagesReturnsFailure() {
            ChatThread thread = stubThread(USER);
            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));
            when(messageRepository
                    .findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            CONVERSATION, MessageRole.USER))
                    .thenReturn(Optional.empty());

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("no_user_message_in_conversation");
        }

        @Test
        void tenantMismatchOnMessageReturnsFailure() {
            ChatThread thread = stubThread(USER);
            ChatMessage message = stubMessage(MESSAGE_ID, "other-tenant", CONVERSATION,
                    MessageRole.USER, false, 0);

            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));
            when(messageRepository
                    .findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            CONVERSATION, MessageRole.USER))
                    .thenReturn(Optional.of(message));

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "direct");

            assertThat(result.valid()).isFalse();
            assertThat(result.reason()).isEqualTo("source_message_tenant_mismatch");
        }

        @Test
        void validConversationSourceReturnsSuccessWithResolvedOriginAndEditCount() {
            ChatThread thread = stubThread(USER);
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 5);

            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));
            when(messageRepository
                    .findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            CONVERSATION, MessageRole.USER))
                    .thenReturn(Optional.of(message));

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "direct");

            assertThat(result.valid()).isTrue();
            assertThat(result.reason()).isNull();
            assertThat(result.sourceMessageId()).isEqualTo(MESSAGE_ID);
            assertThat(result.resolvedOriginAuthor()).isEqualTo(OriginAuthor.USER);
            assertThat(result.sourceMessageRevision()).isEqualTo(5);
        }

        @Test
        void validConversationSourceWithInferredOriginResolvesToAssistant() {
            ChatThread thread = stubThread(USER);
            ChatMessage message = stubMessage(MESSAGE_ID, TENANT, CONVERSATION,
                    MessageRole.USER, false, 0);

            when(threadRepository.findByIdAndTenantId(CONVERSATION, TENANT))
                    .thenReturn(Optional.of(thread));
            when(messageRepository
                    .findFirstByThreadIdAndRoleAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            CONVERSATION, MessageRole.USER))
                    .thenReturn(Optional.of(message));

            GroundingResult result = service.verifyConversationSource(
                    TENANT, USER, CONVERSATION, "inferred");

            assertThat(result.valid()).isTrue();
            assertThat(result.resolvedOriginAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────

    private static ChatMessage stubMessage(String id, String tenantId,
                                           String threadId, MessageRole role,
                                           boolean truncated, int editCount) {
        ChatMessage msg = mock(ChatMessage.class);
        when(msg.getId()).thenReturn(id);
        when(msg.getTenantId()).thenReturn(tenantId);
        when(msg.getThreadId()).thenReturn(threadId);
        when(msg.getRole()).thenReturn(role);
        when(msg.isTruncated()).thenReturn(truncated);
        when(msg.getEditCount()).thenReturn(editCount);
        return msg;
    }

    private static ChatThread stubThread(String ownerId) {
        ChatThread thread = mock(ChatThread.class);
        when(thread.getOwnerId()).thenReturn(ownerId);
        return thread;
    }

    @Test
    void directAttributionRequiresTheWholeStatementAndDoesNotLogEvidence() {
        String claim = "Я живу во Вьетнаме";
        var direct = new MemoryGroundingService.GroundingResult(true, null, "source", OriginAuthor.USER, 0, claim + ".");
        assertThat(direct.attribution(claim)).isEqualTo(OriginAuthor.USER);
        assertThat(direct.toString()).doesNotContain(claim);
        for (String unsupported : java.util.List.of("I live in Vietnam", "Живу во Вьетнаме", "Я живу")) {
            assertThat(direct.attribution(unsupported)).isEqualTo(OriginAuthor.ASSISTANT);
        }
        var multiple = new MemoryGroundingService.GroundingResult(true, null, "s", OriginAuthor.USER,
                0, claim + " и работаю в Дананге.");
        assertThat(multiple.attribution(claim)).isEqualTo(OriginAuthor.ASSISTANT);
        for (String source : java.util.List.of("Я думаю переехать во Вьетнам", "Мой друг живёт во Вьетнаме",
                "Представь, что я живу во Вьетнаме", "В документе написано, что Иван живёт во Вьетнаме",
                "Я больше не живу во Вьетнаме", "«Я живу во Вьетнаме»")) {
            var checked = new MemoryGroundingService.GroundingResult(true, null, "s", OriginAuthor.USER, 0, source);
            assertThat(checked.attribution(claim)).isEqualTo(OriginAuthor.ASSISTANT);
        }
        var denied = new MemoryGroundingService.GroundingResult(true, null, "s", OriginAuthor.USER, 0,
                claim + ". Не запоминай это.");
        assertThat(denied.prohibitsStorage()).isTrue();
    }
}
