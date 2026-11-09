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
                properties, mock(AuditService.class));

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
    void archivedQuestionCannotBeEdited() {
        MessageRepository repository = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        MessageService service = new MessageService(repository,
                mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class));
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
}
