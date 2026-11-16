/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.search.MessageEmbeddingService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MessageServiceBranchTest {

    @Test
    void directEditInvalidatesDependentTurnsAndPreservesOldVersion() {
        MessageRepository repository = mock(MessageRepository.class);
        MessageVersionRepository versions = mock(MessageVersionRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatProperties properties = mock(ChatProperties.class);
        when(properties.maxEditContentLength()).thenReturn(100_000);
        MessageService service = new MessageService(repository, versions, threads,
                properties, mock(AuditService.class),
                mock(MessageEmbeddingService.class));

        ChatMessage question = new ChatMessage("thread", "tenant",
                MessageRole.USER, "Old question", "text/plain");
        ChatMessage answer = new ChatMessage("thread", "tenant",
                MessageRole.ASSISTANT, "Old answer", "text/plain");
        ChatMessage later = new ChatMessage("thread", "tenant",
                MessageRole.USER, "Follow-up", "text/plain");
        when(repository.findByIdAndThreadId(question.getId(), "thread"))
                .thenReturn(Optional.of(question));
        when(repository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                "thread")).thenReturn(List.of(question, answer, later));
        when(repository.save(any(ChatMessage.class))).thenAnswer(i -> i.getArgument(0));

        ChatMessage edited = service.editMessage("tenant", "owner", "thread",
                question.getId(), "New question");

        assertThat(edited.getContent()).isEqualTo("New question");
        assertThat(edited.isEdited()).isTrue();
        assertThat(answer.isTruncated()).isTrue();
        assertThat(later.isTruncated()).isTrue();
        verify(threads).lockThreadForOwner("thread", "tenant", "owner");
        verify(versions).save(any(MessageVersion.class));
    }

    @Test
    void directUserAppendRejectedWhileManagedCompletionIsActive() {
        MessageRepository messages = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatTurnRequestRepository turns = mock(ChatTurnRequestRepository.class);
        when(turns.findFirstByThreadIdAndStatusOrderByCreatedAtDesc(
                "thread", "IN_PROGRESS"))
                .thenReturn(Optional.of(new ChatTurnRequest(
                        java.util.UUID.randomUUID().toString(), "thread", "tenant", "owner")));
        MessageService service = new MessageService(messages,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        service.configureTurnRequests(turns);

        assertThatThrownBy(() -> service.createManualUserMessage(
                "thread", "tenant", "owner", "Concurrent", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("generating");
        verify(threads).lockThreadForOwner("thread", "tenant", "owner");
        org.mockito.Mockito.verifyNoInteractions(messages);
    }

    @Test
    void directEditRejectedWhileManagedCompletionIsActive() {
        MessageRepository messages = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatTurnRequestRepository turns = mock(ChatTurnRequestRepository.class);
        when(turns.findFirstByThreadIdAndStatusOrderByCreatedAtDesc(
                "thread", "IN_PROGRESS"))
                .thenReturn(Optional.of(new ChatTurnRequest(
                        java.util.UUID.randomUUID().toString(), "thread", "tenant", "owner")));
        MessageService service = new MessageService(messages,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        service.configureTurnRequests(turns);

        assertThatThrownBy(() -> service.editMessage(
                "tenant", "owner", "thread", "msg", "Concurrent"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("generating");
        org.mockito.Mockito.verifyNoInteractions(messages);
    }

    @Test
    void sharedThreadListingExcludesArchivedBranchAtQueryTime() {
        MessageRepository messages = mock(MessageRepository.class);
        MessageService service = new MessageService(messages,
                mock(MessageVersionRepository.class), mock(ThreadService.class),
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        when(messages.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                org.mockito.ArgumentMatchers.eq("thread"), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());

        assertThat(service.listMessagesByThreadId("thread", "tenant-1",
                org.springframework.data.domain.PageRequest.of(0, 50)))
                .isEmpty();
        verify(messages).findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                org.mockito.ArgumentMatchers.eq("thread"), any());
    }

    @Test
    void clearingActiveGenerationsIsAlwaysTenantScoped() {
        MessageRepository repository = mock(MessageRepository.class);
        MessageService service = new MessageService(repository,
                mock(MessageVersionRepository.class),
                mock(ThreadService.class),
                mock(ChatProperties.class),
                mock(AuditService.class),
                mock(MessageEmbeddingService.class));

        service.clearActiveGenerations("tenant-a", "thread-a");

        verify(repository).clearActiveGenerations("thread-a", "tenant-a");
    }

    @Test
    void archivedQuestionCannotBeEdited() {
        MessageRepository repository = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        MessageService service = new MessageService(repository,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        ChatMessage archived = new ChatMessage("thread", "tenant",
                MessageRole.USER, "Archived", "text/plain");
        archived.setTruncated(true);
        when(repository.findByIdAndThreadId(archived.getId(), "thread"))
                .thenReturn(Optional.of(archived));

        assertThatThrownBy(() -> service.editMessage("tenant", "owner",
                "thread", archived.getId(), "Modified"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only active user");
    }

    @Test
    void patchContentUpdatesAssistantMessageWithoutTruncation() {
        MessageRepository repository = mock(MessageRepository.class);
        MessageVersionRepository versions = mock(MessageVersionRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatProperties properties = mock(ChatProperties.class);
        when(properties.maxEditContentLength()).thenReturn(100_000);
        MessageService service = new MessageService(repository, versions, threads,
                properties, mock(AuditService.class),
                mock(MessageEmbeddingService.class));

        ChatMessage answer = new ChatMessage("thread", "tenant",
                MessageRole.ASSISTANT, "Original answer", "text/plain");
        when(repository.findByIdAndThreadId(answer.getId(), "thread"))
                .thenReturn(Optional.of(answer));
        when(repository.save(any(ChatMessage.class))).thenAnswer(i -> i.getArgument(0));

        ChatMessage patched = service.patchContent("tenant", "owner", "thread",
                answer.getId(), "Corrected answer");

        assertThat(patched.getContent()).isEqualTo("Corrected answer");
        assertThat(patched.isEdited()).isTrue();
        assertThat(patched.getEditCount()).isEqualTo(1);
        verify(versions).save(any(MessageVersion.class));
    }

    @Test
    void patchContentRejectsUserMessage() {
        MessageRepository repository = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        MessageService service = new MessageService(repository,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        ChatMessage question = new ChatMessage("thread", "tenant",
                MessageRole.USER, "Question", "text/plain");
        when(repository.findByIdAndThreadId(question.getId(), "thread"))
                .thenReturn(Optional.of(question));

        assertThatThrownBy(() -> service.patchContent("tenant", "owner",
                "thread", question.getId(), "Modified"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only active assistant");
    }

    @Test
    void patchContentRejectsEmptyContent() {
        MessageRepository repository = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        MessageService service = new MessageService(repository,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        ChatMessage answer = new ChatMessage("thread", "tenant",
                MessageRole.ASSISTANT, "Answer", "text/plain");
        when(repository.findByIdAndThreadId(answer.getId(), "thread"))
                .thenReturn(Optional.of(answer));

        assertThatThrownBy(() -> service.patchContent("tenant", "owner",
                "thread", answer.getId(), "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Patched content cannot be empty");
    }
}
