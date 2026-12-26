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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.search.MessageEmbeddingService;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;

class MessageServiceBranchTest {
    @Test
    void localTitleRespectsGraphemeBoundariesAndManualOwnership() {
        String family = "👩‍👩‍👧‍👦";
        assertThat(LocalTitle.from(family.repeat(80))).isEqualTo(family.repeat(LocalTitle.LIMIT));
        assertThat(LocalTitle.from("a".repeat(55) + "e\u0301z")).isEqualTo("a".repeat(55) + "e\u0301");
        assertThat(LocalTitle.from("[Attached files]")).isEqualTo("[Attached files]");
        var thread = new ChatThread("tenant", "owner", null, null, null, null);
        assertThat(thread.initializeTitle("Hello")).isTrue();
        assertThat(thread.claimTitleGeneration()).isTrue();
        assertThat(thread.claimTitleGeneration()).isFalse();
        thread.setTitle("Hello");
        assertThat(thread.acceptGeneratedTitle("Late")).isFalse();
        assertThat(thread.getTitle()).isEqualTo("Hello");
    }

    @Test
    void firstUserMessageImmediatelyNamesUntitledThreadEvenWithoutAnAnswer() {
        var messages = mock(MessageRepository.class);
        var threads = mock(ThreadService.class);
        var thread = new ChatThread("tenant", "owner", null, null, null, null);
        when(threads.getThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);
        when(messages.save(any(ChatMessage.class))).thenAnswer(i -> i.getArgument(0));
        var service = new MessageService(messages, mock(MessageVersionRepository.class), threads,
                mock(ChatProperties.class), mock(AuditService.class), mock(MessageEmbeddingService.class));
        service.createManualUserMessage("thread", "tenant", "owner", "  ## **План**\n  проекта 🌎", null);
        assertThat(thread.getTitle()).isEqualTo("План проекта 🌎");
        service.createManualUserMessage("thread", "tenant", "owner", "Next", null);
        assertThat(thread.getTitle()).isEqualTo("План проекта 🌎");
    }


    @Test
    void directEditInvalidatesDependentTurnsAndPreservesOldVersion() {
        MessageRepository repository = mock(MessageRepository.class);
        MessageVersionRepository versions = mock(MessageVersionRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatThread thread = new ChatThread("tenant", "owner", "test", null, null, null);
        when(threads.lockThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);
        ChatProperties properties = mock(ChatProperties.class);
        when(properties.maxEditContentLength()).thenReturn(100_000);
        MessageService service = new MessageService(repository, versions, threads,
                properties, mock(AuditService.class),
                mock(MessageEmbeddingService.class));

        ChatMessage question = new ChatMessage("thread", "tenant",
                MessageRole.USER, "Old question", "text/plain");
        when(repository.findByIdAndThreadId(question.getId(), "thread"))
                .thenReturn(Optional.of(question));
        when(repository.save(any(ChatMessage.class))).thenAnswer(i -> i.getArgument(0));

        ChatMessage edited = service.editMessage("tenant", "owner", "thread",
                question.getId(), "New question");

        assertThat(edited.getContent()).isEqualTo("New question");
        assertThat(edited.isEdited()).isTrue();
        // Dependent turns are truncated via bulk DB update, not in-memory mutation
        verify(repository).truncateMessagesAfter(
                eq("thread"), eq(question.getCreatedAt()), eq(question.getId()));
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

    // ---- activateBranch tests (DEF-006) ----

    /**
     * Builds a message with explicit parentMessageId and returns it.
     * The createdAt uses a slight offset so truncation ordering is deterministic.
     */
    private static ChatMessage msg(String threadId, String tenantId,
                                   MessageRole role, String content, String parentId) {
        ChatMessage m = new ChatMessage(threadId, tenantId, role, content, "text/plain");
        m.setParentMessageId(parentId);
        return m;
    }

    private MessageService buildServiceForBranch(MessageRepository repo, ThreadService threads) {
        ChatTurnRequestRepository turns = mock(ChatTurnRequestRepository.class);
        when(turns.findFirstByThreadIdAndStatusOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(Optional.empty());
        MessageService svc = new MessageService(repo, mock(MessageVersionRepository.class),
                threads, mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        svc.configureTurnRequests(turns);
        return svc;
    }

    @Test
    void activateBranchReconstructsFullAncestorChain() {
        // Tree: A → B1 → C1
        //       A → B2 → C2
        // Activate C1 → chain must be [A, B1, C1]
        MessageRepository repo = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatThread thread = new ChatThread("tenant", "owner", "test", null, null, null);
        when(threads.lockThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);

        ChatMessage a = msg("thread", "tenant", MessageRole.USER, "root", null);
        ChatMessage b1 = msg("thread", "tenant", MessageRole.ASSISTANT, "B1", a.getId());
        ChatMessage c1 = msg("thread", "tenant", MessageRole.USER, "C1", b1.getId());

        when(repo.findByIdAndThreadId(c1.getId(), "thread")).thenReturn(Optional.of(c1));
        when(repo.findByIdAndThreadId(b1.getId(), "thread")).thenReturn(Optional.of(b1));
        when(repo.findByIdAndThreadId(a.getId(), "thread")).thenReturn(Optional.of(a));

        // No descendants beyond C1
        when(repo.findChildrenPreferringActive(eq("thread"), eq(c1.getId()), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        MessageService service = buildServiceForBranch(repo, threads);
        service.activateBranch("tenant", "owner", "thread", c1.getId());

        // Verify untruncateMessages was called with all three IDs (ancestor walk is bottom-up)
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> chainCaptor = ArgumentCaptor.forClass(List.class);
        verify(repo).untruncateMessages(eq("thread"), chainCaptor.capture());
        List<String> chain = chainCaptor.getValue();
        assertThat(chain).containsExactlyInAnyOrder(a.getId(), b1.getId(), c1.getId());

        // Verify active head is set to the last element (leaf)
        assertThat(thread.getActiveHeadMessageId()).isEqualTo(c1.getId());
    }

    @Test
    void activateBranchWithDescendantsIncludesThem() {
        // Tree: A → B → C → D
        // Activate B → chain must be [A, B, C, D]
        MessageRepository repo = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatThread thread = new ChatThread("tenant", "owner", "test", null, null, null);
        when(threads.lockThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);

        ChatMessage a = msg("thread", "tenant", MessageRole.USER, "root", null);
        ChatMessage b = msg("thread", "tenant", MessageRole.ASSISTANT, "B", a.getId());
        ChatMessage c = msg("thread", "tenant", MessageRole.USER, "C", b.getId());
        ChatMessage d = msg("thread", "tenant", MessageRole.ASSISTANT, "D", c.getId());

        when(repo.findByIdAndThreadId(b.getId(), "thread")).thenReturn(Optional.of(b));
        when(repo.findByIdAndThreadId(a.getId(), "thread")).thenReturn(Optional.of(a));
        when(repo.findChildrenPreferringActive(eq("thread"), eq(b.getId()), any(PageRequest.class)))
                .thenReturn(List.of(c));
        when(repo.findChildrenPreferringActive(eq("thread"), eq(c.getId()), any(PageRequest.class)))
                .thenReturn(List.of(d));
        when(repo.findChildrenPreferringActive(eq("thread"), eq(d.getId()), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        MessageService service = buildServiceForBranch(repo, threads);
        service.activateBranch("tenant", "owner", "thread", b.getId());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> chainCaptor = ArgumentCaptor.forClass(List.class);
        verify(repo).untruncateMessages(eq("thread"), chainCaptor.capture());
        assertThat(chainCaptor.getValue())
                .containsExactlyInAnyOrder(a.getId(), b.getId(), c.getId(), d.getId());
        assertThat(thread.getActiveHeadMessageId()).isEqualTo(d.getId());
    }

    @Test
    void activateBranchOnRootMessageTruncatesFromEpoch() {
        // Switching to a root-level alternative: should truncate from EPOCH
        MessageRepository repo = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatThread thread = new ChatThread("tenant", "owner", "test", null, null, null);
        when(threads.lockThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);

        ChatMessage root = msg("thread", "tenant", MessageRole.USER, "alt root", null);
        when(repo.findByIdAndThreadId(root.getId(), "thread")).thenReturn(Optional.of(root));
        when(repo.findChildrenPreferringActive(eq("thread"), eq(root.getId()), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        MessageService service = buildServiceForBranch(repo, threads);
        service.activateBranch("tenant", "owner", "thread", root.getId());

        verify(repo).truncateMessagesAfter("thread", Instant.EPOCH, "");
        verify(repo).untruncateMessages(eq("thread"), eq(List.of(root.getId())));
        assertThat(thread.getActiveHeadMessageId()).isEqualTo(root.getId());
    }

    @Test
    void activateBranchTruncatesFromBranchPointParent() {
        MessageRepository repo = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        ChatThread thread = new ChatThread("tenant", "owner", "test", null, null, null);
        when(threads.lockThreadForOwner("thread", "tenant", "owner")).thenReturn(thread);

        ChatMessage parent = msg("thread", "tenant", MessageRole.USER, "parent", null);
        ChatMessage sibling = msg("thread", "tenant", MessageRole.ASSISTANT, "sibling", parent.getId());

        when(repo.findByIdAndThreadId(sibling.getId(), "thread")).thenReturn(Optional.of(sibling));
        when(repo.findByIdAndThreadId(parent.getId(), "thread")).thenReturn(Optional.of(parent));
        when(repo.findChildrenPreferringActive(eq("thread"), eq(sibling.getId()), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        MessageService service = buildServiceForBranch(repo, threads);
        service.activateBranch("tenant", "owner", "thread", sibling.getId());

        verify(repo).truncateMessagesAfter("thread", parent.getCreatedAt(), parent.getId());
    }

    @Test
    void activateBranchRejectsConcurrentTurn() {
        MessageRepository repo = mock(MessageRepository.class);
        ThreadService threads = mock(ThreadService.class);
        when(threads.lockThreadForOwner("thread", "tenant", "owner"))
                .thenReturn(new ChatThread("tenant", "owner", "test", null, null, null));

        ChatTurnRequestRepository turns = mock(ChatTurnRequestRepository.class);
        when(turns.findFirstByThreadIdAndStatusOrderByCreatedAtDesc("thread", "IN_PROGRESS"))
                .thenReturn(Optional.of(new ChatTurnRequest(
                        java.util.UUID.randomUUID().toString(), "thread", "tenant", "owner")));
        MessageService service = new MessageService(repo, mock(MessageVersionRepository.class),
                threads, mock(ChatProperties.class), mock(AuditService.class),
                mock(MessageEmbeddingService.class));
        service.configureTurnRequests(turns);

        assertThatThrownBy(() -> service.activateBranch("tenant", "owner", "thread", "any-id"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("generating");
        verify(repo, never()).untruncateMessages(anyString(), any());
    }
}
