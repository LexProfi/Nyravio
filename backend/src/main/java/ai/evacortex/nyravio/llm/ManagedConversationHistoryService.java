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

import ai.evacortex.nyravio.artifact.ArtifactService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageAttachment;
import ai.evacortex.nyravio.chat.MessageAttachmentRepository;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.LinkedHashSet;
import java.util.Set;
import ai.evacortex.nyravio.chat.ChatTurnRequest;
import ai.evacortex.nyravio.chat.ChatTurnRequestRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The server, not the browser cache, owns the conversation transcript sent to
 * the model. Only the latest user message is accepted from the client.
 */
@Service
public class ManagedConversationHistoryService {

    static final class HistoryChanged extends IllegalStateException {
        HistoryChanged(String detail) { super(detail); }
    }

    private final ExecutionControl.Cancellations cancellations = new ExecutionControl.Cancellations();

    public reactor.core.publisher.Mono<Void> cancellationSignal(String id, String tenant, String owner, Duration checkInterval) {
        return cancellations.watch(tenant, owner, id, () -> operations != null
                && operations.existsByIdAndTenantIdAndOwnerIdAndStatusIn(id, tenant, owner, java.util.List.of("IN_PROGRESS", "COMPLETED")), checkInterval);
    }

    private record TurnKey(String tenant, String owner, String id) {}
    private final java.util.concurrent.ConcurrentMap<TurnKey, ResponseAccumulator> liveUsage =
            new java.util.concurrent.ConcurrentHashMap<>();

    void trackUsage(String id, String tenant, String owner, ResponseAccumulator accumulator) {
        liveUsage.putIfAbsent(new TurnKey(tenant, owner, id), accumulator);
    }

    void releaseUsage(String id, String tenant, String owner, ResponseAccumulator accumulator) {
        liveUsage.remove(new TurnKey(tenant, owner, id), accumulator);
    }

    // Both explicit Stop and transport failure seal the same row under the conversation lock.
    // Read the latest committed prefix, since admission may have loaded a stale entity.
    private void sealUsage(ChatTurnRequest turn) {
        var key = new TurnKey(turn.getTenantId(), turn.getOwnerId(), turn.getId());
        var live = liveUsage.get(key);
        if (live == null) return;
        String checkpoint = operations.lockPartialCheckpoint(key.id(), key.tenant(), key.owner());
        if (checkpoint != null) turn.sealPartial(live.sealUsage(checkpoint));
    }

    private final ArtifactService artifacts;
    private final ThreadService threadService;
    private final MessageRepository messageRepository;
    private final ThreadRepository threadRepository;
    private final ChatTurnRequestRepository operations;
    private final MessageService messageService;
    private final FileUploadRepository fileUploads;
    private final MessageAttachmentRepository messageAttachments;
    private final int maxHistoryMessages;
    private final int maxBranchLoad;
    private ai.evacortex.nyravio.corpus.DocumentCitationService documents;

    @Autowired
    void documentAccess(ai.evacortex.nyravio.corpus.DocumentCitationService documents) {
        this.documents = documents;
    }

    private static final Duration ABANDONED_REQUEST_AGE = Duration.ofHours(1);

    public ManagedConversationHistoryService(ThreadService threadService,
                                             MessageRepository messageRepository) {
        this(threadService, messageRepository, null, null, null, null, null);
    }

    public ManagedConversationHistoryService(ThreadService threadService,
                                             MessageRepository messageRepository,
                                             ThreadRepository threadRepository,
                                             ChatTurnRequestRepository operations,
                                             MessageService messageService) {
        this(threadService, messageRepository, threadRepository, operations,
                messageService, null, null);
    }

    @Autowired
    public ManagedConversationHistoryService(ThreadService threadService,
                                             MessageRepository messageRepository,
                                             ThreadRepository threadRepository,
                                             ChatTurnRequestRepository operations,
                                             MessageService messageService,
                                             FileUploadRepository fileUploads,
                                             MessageAttachmentRepository messageAttachments,
                                             CompletionProperties completionProperties,
                                             ArtifactService artifacts) {
        this.artifacts = artifacts;
        this.threadService = threadService;
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
        this.operations = operations;
        this.messageService = messageService;
        this.fileUploads = fileUploads;
        this.messageAttachments = messageAttachments;
        this.maxHistoryMessages = completionProperties.maxHistoryMessages();
        this.maxBranchLoad = completionProperties.maxBranchLoad();
    }

    ManagedConversationHistoryService(ThreadService threadService,
                                      MessageRepository messageRepository,
                                      ThreadRepository threadRepository,
                                      ChatTurnRequestRepository operations,
                                      MessageService messageService,
                                      FileUploadRepository fileUploads,
                                      MessageAttachmentRepository messageAttachments) {
        this.threadService = threadService;
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
        this.operations = operations;
        this.messageService = messageService;
        this.fileUploads = fileUploads;
        this.messageAttachments = messageAttachments;
        this.artifacts = null;
        this.maxHistoryMessages = 1000;
        this.maxBranchLoad = 5000;
    }

    public record PreparedTurn(List<MessageEntry> messages, String userMessageId,
                               String assistantParentId, int assistantParentEditCount,
                               List<String> restoredFileIds, PartialReceipt receipt) {
        public PreparedTurn(List<MessageEntry> messages, String userMessageId, String assistantParentId,
                            int assistantParentEditCount, List<String> restoredFileIds) {
            this(messages, userMessageId, assistantParentId, assistantParentEditCount, restoredFileIds, null);
        }
    }

    /** Commit the conversation and its first user message together, or neither. */
    @Transactional
    public PreparedTurn prepareFirstTurn(String threadId, String tenantId, String ownerId,
                                         String projectId, String content, String requestId,
                                         List<String> fileIds) {
        threadService.insertFirstTurnThread(threadId, tenantId, ownerId, projectId);
        return prepareTurn(threadId, tenantId, ownerId, content, requestId,
                null, null, null, fileIds);
    }

    /**
     * Reserve a managed turn under an owner-scoped database row lock. Branch
     * changes and the new user turn are committed together. A duplicate
     * request ID is ALWAYS refused: side-effect tools must never replay.
     */
    // This public overload is itself a Spring entry point. Without a
    // transaction, its call to the longer overload is self-invocation and
    // bypasses @Transactional, leaving the pessimistic lock unprotected.
    @Transactional
    public PreparedTurn prepareTurn(String threadId, String tenantId, String ownerId,
                                    String content, String requestId, String action,
                                    String targetMessageId, String expectedHeadId) {
        return prepareTurn(threadId, tenantId, ownerId, content, requestId, action,
                targetMessageId, expectedHeadId, List.of());
    }

    @Transactional
    public PreparedTurn prepareTurn(String threadId, String tenantId, String ownerId,
                                    String content, String requestId, String action,
                                    String targetMessageId, String expectedHeadId,
                                    List<String> fileIds) {
        return prepareTurn(threadId, tenantId, ownerId, content, requestId, action, targetMessageId,
                expectedHeadId, fileIds, null, null);
    }

    @Transactional
    public PreparedTurn prepareTurn(String threadId, String tenantId, String ownerId,
                                    String content, String requestId, String action,
                                    String targetMessageId, String expectedHeadId, List<String> fileIds,
                                    String selectedArtifact, String selectedVersion) {
        if (requestId == null) {
            throw new IllegalArgumentException("A canonical UUID request_id is required");
        }
        try {
            if (!requestId.equals(UUID.fromString(requestId).toString())) {
                throw new IllegalArgumentException("A canonical UUID request_id is required");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("A canonical UUID request_id is required");
        }
        if (threadRepository == null || operations == null || messageService == null) {
            throw new IllegalStateException("Managed turn persistence is unavailable");
        }
        ChatThread thread = threadRepository.lockOwned(threadId, tenantId, ownerId)
                .orElseThrow(() -> new IllegalArgumentException("Thread not found or forbidden"));
        if (operations.existsById(requestId)) {
            throw new HistoryChanged("Duplicate request_id; refresh conversation before retry");
        }
        var active = operations.findFirstByThreadIdAndStatusOrderByCreatedAtDesc(
                threadId, "IN_PROGRESS");
        if (active.isPresent()) {
            if (active.get().getUpdatedAt().isAfter(Instant.now().minus(ABANDONED_REQUEST_AGE))) {
                throw new HistoryChanged("A generation is already active in this conversation");
            }
            // A process crash may leave an interrupted branch active in the DB.
            // Restore its predecessor before admitting another request.
            String restoredHeadId = restoreFailedBranch(active.get());
            active.get().finish(false);
            operations.saveAndFlush(active.get());
            if (restoredHeadId != null) {
                thread.setActiveHeadMessageId(restoredHeadId);
            }
            // Force the unique active_thread_key to be cleared before
            // Hibernate inserts the next request in the same transaction.
        }

        List<ChatMessage> live;
        boolean partialRecentWindow = false;
        String headId = thread.getActiveHeadMessageId();
        if (targetMessageId == null || targetMessageId.isBlank()) {
            // The normal hot path must not load an unbounded full transcript.
            if (headId != null) {
                // CHAT-01: Walk the ancestor chain from the active head.
                live = new ArrayList<>(messageRepository.findAncestorChain(
                        threadId, headId, maxHistoryMessages));
                partialRecentWindow = live.size() >= maxHistoryMessages;
            } else {
                // Fallback for threads without active head (pre-migration).
                var newest = messageRepository
                        .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                                threadId, PageRequest.of(0, maxHistoryMessages));
                live = new ArrayList<>(newest.getContent());
                Collections.reverse(live);
                partialRecentWindow = newest.hasNext();
            }
        } else {
            // Historical branch operations may target a message outside the
            // recent window. Load with a generous but bounded page.
            if (headId != null) {
                live = new ArrayList<>(messageRepository.findAncestorChain(
                        threadId, headId, maxBranchLoad));
            } else {
                var fullPage = messageRepository
                        .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                                threadId, PageRequest.of(0, maxBranchLoad));
                live = new ArrayList<>(fullPage.getContent());
            }
        }
        // Prefer the persisted head pointer for the concurrency check;
        // fall back to the scan for threads not yet migrated.
        String actualHead = thread.getActiveHeadMessageId();
        if (actualHead == null && !live.isEmpty()) {
            actualHead = live.getLast().getId();
        }
        if (!java.util.Objects.equals(expectedHeadId, actualHead)) {
            throw new HistoryChanged("Conversation changed; reload it before sending");
        }
        boolean regenerate = "regenerate".equals(action);
        boolean edit = "edit".equals(action);
        if (action != null && !action.isBlank() && !regenerate && !edit) {
            throw new IllegalArgumentException("Unknown managed branch action");
        }
        if ((edit || regenerate) != (targetMessageId != null && !targetMessageId.isBlank())) {
            throw new IllegalArgumentException("A branch action requires a target message ID");
        }
        if (regenerate && fileIds != null && !fileIds.isEmpty()) {
            throw new IllegalArgumentException("Regeneration cannot attach new files");
        }

        List<String> replacedMessageIds = new ArrayList<>();
        List<String> inheritedEditFileIds = List.of();
        if (edit || regenerate) {
            int targetIndex = -1;
            for (int i = 0; i < live.size(); i++) {
                if (live.get(i).getId().equals(targetMessageId)) {
                    targetIndex = i;
                    break;
                }
            }
            if (targetIndex < 0) {
                throw new IllegalArgumentException("Target message is not on the active branch");
            }
            MessageRole targetRole = live.get(targetIndex).getRole();
            if (edit && targetRole != MessageRole.USER
                    || regenerate && targetRole != MessageRole.ASSISTANT
                            && targetRole != MessageRole.USER) {
                throw new IllegalArgumentException("Branch target has the wrong message role");
            }
            if (edit && (fileIds == null || fileIds.isEmpty())
                    && messageAttachments != null) {
                // The edit UI changes only the user's text. Carry forward the
                // original server-owned attachments unless replacements were
                // explicitly supplied; otherwise edited document questions
                // silently lose their evidence.
                inheritedEditFileIds = messageAttachments
                        .findAllByIdMessageIdOrderByDisplayOrderAsc(targetMessageId)
                        .stream().map(MessageAttachment::getFileId).toList();
            }
            int cutoff = targetIndex;
            if (regenerate) {
                if (targetRole == MessageRole.USER) {
                    // Retry a persisted USER message after a stream interruption.
                    cutoff = targetIndex + 1;
                } else {
                    // Replaying the final assistant answer must not reuse tool
                    // executions from its previous generation.
                    while (cutoff > 0 && live.get(cutoff - 1).getRole() != MessageRole.USER) {
                        cutoff--;
                    }
                }
            }
            // Do not destroy old replies, tool calls, attachments or versions.
            // They remain persisted but are no longer part of active model context.
            for (int i = cutoff; i < live.size(); i++) {
                replacedMessageIds.add(live.get(i).getId());
                live.get(i).setTruncated(true);
            }
            messageRepository.saveAll(live.subList(cutoff, live.size()));
            live = new ArrayList<>(live.subList(0, cutoff));
            // Advance the persisted head to the new branch tail. For edits
            // the subsequent createMessage call will set it again; for
            // regeneration this is the final update before completion.
            if (!live.isEmpty()) {
                thread.setActiveHeadMessageId(live.getLast().getId());
            }
        }

        List<String> restoredFileIds = inheritedEditFileIds;
        List<String> effectiveFileIds = inheritedEditFileIds.isEmpty()
                ? fileIds : inheritedEditFileIds;
        ChatMessage persistedUser = null;
        if (!regenerate) {
            if (content == null || content.isBlank()) {
                throw new IllegalArgumentException("A new user message is required");
            }
            // Compute parentMessageId for the new user message:
            // - Normal send: parent = tail of active branch
            // - Edit: parent = same parent as the edited message (creates sibling)
            String userParentId = null;
            if (edit && targetMessageId != null) {
                // The edit becomes a sibling of the original: same parent.
                var original = messageRepository.findByIdAndThreadId(targetMessageId, threadId);
                if (original.isPresent()) {
                    userParentId = original.get().getParentMessageId();
                }
            } else if (!live.isEmpty()) {
                userParentId = live.getLast().getId();
            }
            persistedUser = messageService.createMessage(threadId, tenantId, ownerId,
                    MessageRole.USER, content, null, null, null, userParentId, null,
                    null, null, null);
            if (effectiveFileIds != null && !effectiveFileIds.isEmpty()) {
                if (fileUploads == null || messageAttachments == null) {
                    throw new IllegalStateException("Attachment persistence is unavailable");
                }
                Set<String> ids = new LinkedHashSet<>(effectiveFileIds);
                if (ids.size() != effectiveFileIds.size() || ids.contains(null)
                        || ids.stream().anyMatch(String::isBlank)) {
                    throw new IllegalArgumentException("Duplicate or invalid attachment ID");
                }
                List<FileUpload> accessible = fileUploads
                        .findAllByIdInAndTenantIdAndOwnerIdAndStatus(
                                ids, tenantId, ownerId, FileUploadStatus.READY);
                if (accessible.size() != ids.size()) {
                    throw new IllegalArgumentException("Attachment not owned by this user");
                }
                List<MessageAttachment> links = new ArrayList<>();
                int order = 0;
                for (String fileId : ids) {
                    links.add(new MessageAttachment(persistedUser.getId(), fileId, order++));
                }
                messageAttachments.saveAll(links);
            }
            live.add(persistedUser);
        } else if (live.isEmpty() || live.getLast().getRole() != MessageRole.USER) {
            // Regeneration must continue directly after a persisted user turn.
            // A tool/assistant chain is never reused as an implied user request.
            throw new IllegalArgumentException(
                    "Regeneration requires a preceding user message");
        } else if (messageAttachments != null) {
            // The original user turn may contain uploaded files. Never rely on
            // browser-provided attachment IDs when replaying a stored question.
            restoredFileIds = messageAttachments
                    .findAllByIdMessageIdOrderByDisplayOrderAsc(live.getLast().getId())
                    .stream().map(MessageAttachment::getFileId).toList();
        }

        // Acquire the request's durable idempotency claim while holding the lock.
        ChatTurnRequest operation = new ChatTurnRequest(
                requestId, threadId, tenantId, ownerId);
        operation.rememberReplacedBranch(replacedMessageIds,
                persistedUser != null ? persistedUser.getId()
                        : regenerate && replacedMessageIds.isEmpty() ? live.getLast().getId() : null);
        operations.saveAndFlush(operation);
        thread.setUpdatedAt(Instant.now());
        threadRepository.save(thread);
        List<MessageEntry> result = new ArrayList<>();
        int start = Math.max(0, live.size() - maxHistoryMessages);
        // Never start the window inside a tool exchange.
        if (partialRecentWindow || start > 0) {
            // An already-paged 1000-message slice may begin halfway through
            // a tool chain, even though 'start' is zero in the local slice.
            while (start < live.size() && live.get(start).getRole() != MessageRole.USER) {
                start++;
            }
        }
        var withheld = withheldAnswers(thread, live.subList(start, live.size()));
        var context = selectedArtifact == null
                ? restoreArtifacts(threadId, tenantId, live.subList(start, live.size()))
                : java.util.Map.<String, ArtifactService.Source>of();
        for (int i = start; i < live.size(); i++) {
            ChatMessage msg = live.get(i);
            if (msg.getRole() == MessageRole.SYSTEM) {
                // Legacy public message creation once accepted privileged roles.
                // They remain in the database but cannot become trusted prompts.
                continue;
            }
            // A selected excerpt replaces artifact-only turns. Synthetic assistant
            // placeholders here would teach the model to repeat them in revisions.
            if (selectedArtifact != null && msg.getRole() == MessageRole.ASSISTANT
                    && (msg.getToolCalls() == null || msg.getToolCalls().isBlank())
                    && (msg.getContent() == null || msg.getContent().isBlank())) {
                continue;
            }
            result.add(entry(msg, context, withheld));
        }
        if (selectedArtifact != null) {
            // Treat the open item like an attached source for the current question.
            // It is neither a policy nor an example of an assistant response.
            var selected = artifacts.selectedSource(threadId, tenantId, selectedArtifact, selectedVersion);
            result.add(result.size() - 1, new MessageEntry(LlmRole.USER, selected.text(), null, null,
                    null, "nyravio.canvas", null, MessageEntry.InstructionOrigin.CANVAS, selected.ranges())
                    .withDependencies(ResponseProvenance.dependencies(selected.metadata(), thread.getProjectId())));
        }
        String userMsgId = persistedUser != null ? persistedUser.getId() : null;
        // assistantParentId: the message the assistant response should be a
        // child of.  For normal sends / edits this is the just-persisted user
        // message.  For regeneration it is the last message on the truncated
        // branch (the original user question).
        String assistantParentId;
        int assistantParentEditCount;
        if (persistedUser != null) {
            assistantParentId = persistedUser.getId();
            assistantParentEditCount = persistedUser.getEditCount();
        } else if (regenerate && !live.isEmpty()) {
            assistantParentId = live.getLast().getId();
            assistantParentEditCount = live.getLast().getEditCount();
        } else {
            assistantParentId = null;
            assistantParentEditCount = 0;
        }
        return new PreparedTurn(List.copyOf(sanitizeToolHistory(result)),
                userMsgId, assistantParentId, assistantParentEditCount,
                restoredFileIds, operation.replacedMessageIds().isEmpty() && assistantParentId != null
                        ? new PartialReceipt(operation.partialKey(), assistantParentEditCount) : null);
    }

    /** Serialize with both turn admission and terminal rollback. Never re-enter generation. */
    @Transactional
    public boolean keepPartial(String id, String threadId, String tenant, String owner, String text, String receipt) {
        if (text == null || text.isBlank() || receipt == null || threadId == null) return false;
        var thread = threadRepository.lockOwned(threadId, tenant, owner).orElse(null);
        if (thread == null) return false;
        if (!threadService.canAccessProject(thread)) {
            throw new ai.evacortex.nyravio.error.ForbiddenOperationException("Project access unavailable");
        }
        if (thread.isArchived()) return false;
        var turn = operations.findFirstByThreadIdOrderByCreatedAtDesc(threadId).orElse(null);
        if (turn == null || !turn.getId().equals(id) || !tenant.equals(turn.getTenantId())
                || !owner.equals(turn.getOwnerId()) || !"FAILED".equals(turn.getStatus())) return false;
        if (turn.keptMessageId() != null) {
            return turn.keptMessageId().equals(thread.getActiveHeadMessageId())
                    && messageRepository.findByIdAndThreadId(turn.keptMessageId(), threadId)
                            .filter(m -> "partial".equals(m.getFinishReason()) && text.equals(m.getContent())).isPresent();
        }
        String parentId = turn.replacementUserMessageId();
        if (parentId == null || !parentId.equals(thread.getActiveHeadMessageId())
                || !turn.replacedMessageIds().isEmpty() || turn.partialKey() == null) return false;
        var parent = messageRepository.findByIdAndThreadId(parentId, threadId).orElse(null);
        if (parent == null || !tenant.equals(parent.getTenantId()) || parent.getRole() != MessageRole.USER
                || parent.isTruncated()
                || !new PartialReceipt(turn.partialKey(), parent.getEditCount()).verifies(text, receipt)) return false;
        var saved = messageService.createMessage(threadId, tenant, owner, MessageRole.ASSISTANT, text,
                null, null, null, parentId, null, null, "partial",
                PartialEvidence.forPrefix(turn.partialProvenance(), text.length(), operations.recordedActions(id, tenant, owner)));
        turn.markKept(saved.getId());
        return true;
    }

    @Transactional
    public void checkpointProvenance(String id, String tenant, String owner, String metadata) {
        if (operations.retainProvenance(id, tenant, owner, metadata) != 1) {
            throw new java.util.concurrent.CancellationException("Turn no longer active");
        }
    }

    public enum StopOutcome { STOPPED, COMPLETED, UNCONFIRMED }

    /** Resolve Stop against the same unique request ID used by admission. */
    @Transactional
    public StopOutcome settleTurn(String id, String tenant, String owner) {
        try {
            if (id == null || !UUID.fromString(id).toString().equals(id)) return StopOutcome.UNCONFIRMED;
        } catch (IllegalArgumentException invalid) {
            return StopOutcome.UNCONFIRMED;
        }
        if (operations.preventAdmission(id, tenant, owner) == 1 || cancelTurn(id, tenant, owner)) {
            return StopOutcome.STOPPED;
        }
        return operations.existsByIdAndTenantIdAndOwnerIdAndStatus(id, tenant, owner, "COMPLETED")
                ? StopOutcome.COMPLETED : StopOutcome.UNCONFIRMED;
    }

    /**
     * Confirmed cancellation. Unlike best-effort stream cleanup, this must not
     * report success for an unknown request (e.g. Stop raced with admission)
     * or for a request whose answer already committed.
     */
    @Transactional
    public boolean cancelTurn(String requestId, String tenantId, String ownerId) {
        if (requestId == null || operations == null || threadRepository == null) {
            return false;
        }
        var found = operations.findById(requestId);
        if (found.isEmpty()) return false;
        ChatTurnRequest operation = found.get();
        if (!tenantId.equals(operation.getTenantId())
                || !ownerId.equals(operation.getOwnerId())) {
            return false;
        }
        if (operation.getThreadId() == null) return "FAILED".equals(operation.getStatus());
        var threadOpt = threadRepository.lockOwned(
                operation.getThreadId(), tenantId, ownerId);
        if (threadOpt.isEmpty()) {
            return false;
        }
        if (operations.existsByIdAndTenantIdAndOwnerIdAndStatus(
                requestId, tenantId, ownerId, "FAILED")) {
            cancellations.afterCommit(tenantId, ownerId, requestId);
            return true; // Already cancelled, idempotent.
        }
        if (!operations.existsByIdAndTenantIdAndOwnerIdAndStatus(
                requestId, tenantId, ownerId, "IN_PROGRESS")) {
            return false; // Completed, or not yet durably admitted.
        }
        String restoredHeadId = restoreFailedBranch(operation);
        if (restoredHeadId != null) {
            threadOpt.get().setActiveHeadMessageId(restoredHeadId);
        }
        sealUsage(operation);
        operation.finish(false);
        operations.save(operation);
        cancellations.afterCommit(tenantId, ownerId, requestId);
        return true;
    }

    @Transactional
    public void finishTurn(String requestId, String tenantId, String ownerId,
                           boolean succeeded) {
        if (requestId == null || operations == null) return;
        var existing = operations.findById(requestId);
        if (existing.isEmpty()) return;
        ChatTurnRequest operation = existing.get();
        if (!operation.getTenantId().equals(tenantId)
                || !operation.getOwnerId().equals(ownerId)) return;
        if (operation.getThreadId() == null) return;
        // Match lock ordering with prepareTurn. This also prevents an
        // unsuccessful operation from restoring messages over a newer turn.
        ChatThread finishThread = null;
        if (threadRepository != null) {
            finishThread = threadRepository.lockOwned(operation.getThreadId(), tenantId, ownerId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Thread not found or forbidden"));
        }
        if (!operations.existsByIdAndTenantIdAndOwnerIdAndStatus(
                requestId, tenantId, ownerId, "IN_PROGRESS")) return;
        if (!succeeded) {
            String restoredHeadId = restoreFailedBranch(operation);
            if (restoredHeadId != null && finishThread != null) {
                finishThread.setActiveHeadMessageId(restoredHeadId);
            }
        }
        if (!succeeded) sealUsage(operation);
        operation.finish(succeeded);
        operations.save(operation);
    }

    /**
     * Called inside the final answer/tool/artifact persistence transaction.
     * A cancelled or reclaimed request MUST NOT commit a late answer. Checking
     * the database after acquiring the same thread lock as prepareTurn avoids
     * trusting an outdated first-level JPA entity snapshot.
     */
    @Transactional
    public void completeTurnOrThrow(String requestId, String tenantId, String ownerId) {
        if (requestId == null || operations == null || threadRepository == null) {
            throw new IllegalStateException("Managed completion state is unavailable");
        }
        ChatTurnRequest operation = operations.findById(requestId)
                .orElseThrow(() -> new IllegalStateException("Unknown managed request"));
        if (!tenantId.equals(operation.getTenantId())
                || !ownerId.equals(operation.getOwnerId())) {
            throw new IllegalStateException("Managed request is not owned by this user");
        }
        threadRepository.lockOwned(operation.getThreadId(), tenantId, ownerId)
                .orElseThrow(() -> new IllegalStateException(
                        "Conversation no longer belongs to request owner"));
        if (!operations.existsByIdAndTenantIdAndOwnerIdAndStatus(
                requestId, tenantId, ownerId, "IN_PROGRESS")) {
            throw new IllegalStateException(
                    "Managed request expired or was cancelled before persistence");
        }
        operation.finish(true);
        operations.save(operation);
    }

    /**
     * Compensate only the exact messages archived by this request. A failed
     * edit's replacement user turn is itself archived, not deleted.
     * Ordinary failed sends keep their user turn for a safe retry.
     *
     * @return the original active head message ID before the branch modification,
     *         or {@code null} if no branch was replaced (normal failed send)
     */
    private String restoreFailedBranch(ChatTurnRequest operation) {
        if (messageRepository == null) return null;
        List<String> replacedIds = operation.replacedMessageIds();
        List<ChatMessage> restore = new ArrayList<>();
        for (String id : replacedIds) {
            messageRepository.findByIdAndThreadId(id, operation.getThreadId())
                    .filter(message -> message.getTenantId().equals(operation.getTenantId()))
                    .ifPresent(message -> {
                        if (message.isTruncated()) {
                            message.setTruncated(false);
                            restore.add(message);
                        }
                    });
        }
        if (!restore.isEmpty()) {
            messageRepository.saveAll(restore);
        }
        if (!replacedIds.isEmpty() && operation.replacementUserMessageId() != null) {
            messageRepository.findByIdAndThreadId(
                            operation.replacementUserMessageId(), operation.getThreadId())
                    .filter(message -> message.getTenantId().equals(operation.getTenantId()))
                    .ifPresent(message -> {
                        message.setTruncated(true);
                        messageRepository.save(message);
                    });
        }
        // Truncate any assistant/tool descendants of the failed turn that were
        // persisted after the original head. This covers partial responses that
        // committed before the cancellation/failure was observed.
        if (replacedIds.isEmpty() && operation.replacementUserMessageId() != null) {
            messageRepository.findByIdAndThreadId(operation.replacementUserMessageId(), operation.getThreadId())
                    .filter(user -> user.getTenantId().equals(operation.getTenantId()))
                    .ifPresent(user -> messageRepository.truncateMessagesAfter(
                            operation.getThreadId(), user.getCreatedAt(), user.getId()));
            return operation.replacementUserMessageId();
        }
        if (!replacedIds.isEmpty()) {
            String originalHeadId = replacedIds.getLast();
            messageRepository.findByIdAndThreadId(originalHeadId, operation.getThreadId())
                    .ifPresent(originalHead -> messageRepository.truncateMessagesAfter(
                            operation.getThreadId(),
                            originalHead.getCreatedAt(), originalHead.getId()));
            return originalHeadId;
        }
        return null;
    }

    @Transactional(readOnly = true)
    public List<MessageEntry> forNewUserMessage(String threadId,
                                                String tenantId,
                                                String userId,
                                                String newContent) {
        if (newContent == null || newContent.isBlank()) {
            throw new IllegalArgumentException("A new user message is required");
        }
        // Enforce tenant AND owner before accessing messages by thread ID.
        ChatThread thread = threadService.getThread(threadId, tenantId, userId);

        String headId = thread.getActiveHeadMessageId();
        List<ChatMessage> persisted;
        boolean completeFromTurnStart;
        if (headId != null) {
            persisted = messageRepository.findAncestorChain(
                    threadId, headId, maxHistoryMessages);
            completeFromTurnStart = persisted.size() < maxHistoryMessages;
        } else {
            var page = messageRepository
                    .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            threadId, PageRequest.of(0, maxHistoryMessages));
            persisted = new ArrayList<>(page.getContent());
            Collections.reverse(persisted);
            completeFromTurnStart = !page.hasNext();
        }

        List<MessageEntry> history = new ArrayList<>(persisted.size() + 1);
        var withheld = withheldAnswers(thread, persisted);
        var context = restoreArtifacts(threadId, tenantId, persisted);
        for (ChatMessage message : persisted) {
            if (message.isTruncated()
                    || message.getRole() == MessageRole.SYSTEM) {
                continue;
            }
            // When a long history is paged, discard the incomplete leading
            // assistant/tool chain rather than creating orphan tool messages.
            if (!completeFromTurnStart) {
                if (message.getRole() != ai.evacortex.nyravio.chat.MessageRole.USER) {
                    continue;
                }
                completeFromTurnStart = true;
            }
            history.add(entry(message, context, withheld));
        }
        List<MessageEntry> safeHistory = sanitizeToolHistory(history);
        safeHistory.add(new MessageEntry(LlmRole.USER, newContent, null, null));
        return List.copyOf(safeHistory);
    }

    /**
     * A persisted conversation may contain an incomplete tool execution after
     * cancellation or a process crash. Never send unmatched tool results or
     * tool-call declarations to providers that require exact pairing.
     */
    /**
     * Compatibility path for regeneration clients that still send a truncated
     * visible transcript. It must correspond to a contiguous sequence of
     * actual persisted messages. Never trust roles, text or tool metadata
     * supplied in a request as the authoritative source of chat history.
     */
    @Transactional(readOnly = true)
    public List<MessageEntry> forVerifiedLegacyPrefix(
            String threadId, String tenantId, String userId,
            List<MessageEntry> supplied) {
        if (supplied == null || supplied.isEmpty()
                || supplied.getLast().role() != LlmRole.USER) {
            throw new IllegalArgumentException(
                    "Legacy regeneration requires a persisted user question");
        }
        if (supplied.stream().anyMatch(m -> m.role() == LlmRole.SYSTEM
                || m.role() == LlmRole.DEVELOPER)) {
            throw new IllegalArgumentException("Privileged roles are not accepted in chat history");
        }
        ChatThread thread = threadService.getThread(threadId, tenantId, userId);

        String headId = thread.getActiveHeadMessageId();
        List<ChatMessage> stored;
        boolean fullHistory;
        if (headId != null) {
            stored = new ArrayList<>(messageRepository.findAncestorChain(
                    threadId, headId, maxHistoryMessages));
            fullHistory = stored.size() < maxHistoryMessages;
        } else {
            var page = messageRepository
                    .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                            threadId, PageRequest.of(0, maxHistoryMessages));
            stored = new ArrayList<>(page.getContent());
            Collections.reverse(stored);
            fullHistory = !page.hasNext();
        }

        // Legacy callers are not allowed to branch by replaying an arbitrary
        // substring of browser-provided text. Older turns require the explicit
        // server-owned branch_target_id protocol.
        if (stored.isEmpty() || stored.getLast().getRole() != MessageRole.USER) {
            throw new IllegalArgumentException(
                    "Legacy regeneration requires a pending last user turn");
        }

        List<Integer> visible = new ArrayList<>();
        for (int i = 0; i < stored.size(); i++) {
            ChatMessage message = stored.get(i);
            if (message.isTruncated()
                    || message.getRole() == MessageRole.SYSTEM
                    || message.getRole() == ai.evacortex.nyravio.chat.MessageRole.TOOL
                    || (message.getRole() == ai.evacortex.nyravio.chat.MessageRole.ASSISTANT
                        && message.getToolCalls() != null
                        && !message.getToolCalls().isBlank())) {
                continue;
            }
            visible.add(i);
        }

        int end = -1;
        for (int start = 0; start + supplied.size() <= visible.size(); start++) {
            boolean match = true;
            for (int j = 0; j < supplied.size(); j++) {
                ChatMessage original = stored.get(visible.get(start + j));
                MessageEntry incoming = supplied.get(j);
                if (incoming.role() != LlmRole.valueOf(original.getRole().name())
                        || !java.util.Objects.equals(incoming.content(),
                                original.getContent())
                        || incoming.toolCalls() != null
                        || incoming.toolCallId() != null) {
                    match = false;
                    break;
                }
            }
            if (match) {
                end = visible.get(start + supplied.size() - 1) + 1;
            }
        }
        if (end < 0 || end != stored.size()) {
            throw new IllegalArgumentException(
                    "Legacy prefix must end at the current active user message");
        }

        List<MessageEntry> prefix = new ArrayList<>();
        boolean started = fullHistory;
        var withheld = withheldAnswers(thread, stored.subList(0, end));
        var context = restoreArtifacts(threadId, tenantId, stored.subList(0, end));
        for (ChatMessage message : stored.subList(0, end)) {
            if (message.isTruncated() || message.getRole() == MessageRole.SYSTEM) {
                continue;
            }
            if (!started) {
                if (message.getRole() != ai.evacortex.nyravio.chat.MessageRole.USER) {
                    continue;
                }
                started = true;
            }
            prefix.add(entry(message, context, withheld));
        }
        return List.copyOf(sanitizeToolHistory(prefix));
    }

    private java.util.Map<String, ArtifactService.Source> restoreArtifacts(String thread, String tenant,
                                                            List<ChatMessage> branch) {
        if (artifacts == null) return java.util.Map.of();
        var ids = branch.stream().filter(m -> m.getRole() == MessageRole.ASSISTANT && !m.isTruncated()
                && (m.getToolCalls() == null || m.getToolCalls().isBlank()))
                .map(ChatMessage::getId).toList();
        return artifacts.recentSources(thread, tenant, ids);
    }

    // A prior answer may quote a withdrawn excerpt even when its tool result only stores status.
    private record HistoryAccess(java.util.Set<String> blocked,
                                 java.util.Map<String, List<ResponseProvenance.Document>> dependencies) {}

    private HistoryAccess withheldAnswers(ChatThread thread, List<ChatMessage> window) {
        var blocked = new java.util.HashSet<String>();
        var byMessage = new java.util.HashMap<String, List<ResponseProvenance.Document>>();
        for (var message : window) {
            if (message.getRole() != MessageRole.ASSISTANT || message.isTruncated()) continue;
            try {
                var refs = ResponseProvenance.references(message.getMetadata());
                if (refs == null || refs.dependencies().isEmpty()) continue;
                if (!java.util.Objects.equals(thread.getProjectId(), refs.project())) blocked.add(message.getId());
                else byMessage.put(message.getId(), refs.dependencies());
            } catch (RuntimeException invalid) {
                blocked.add(message.getId());
            }
        }
        if (!byMessage.isEmpty()) {
            var dependencies = byMessage.values().stream().flatMap(List::stream)
                    .collect(java.util.stream.Collectors.toSet());
            if (dependencies.size() > 512 || documents == null) {
                blocked.addAll(byMessage.keySet());
                return new HistoryAccess(blocked, byMessage);
            }
            var live = documents.currentEvidence(thread.getTenantId(), thread.getOwnerId(),
                    thread.getProjectId(), dependencies);
            byMessage.forEach((id, refs) -> {
                if (!live.containsAll(refs)) blocked.add(id);
            });
        }
        return new HistoryAccess(blocked, byMessage);
    }

    private static MessageEntry entry(ChatMessage message, java.util.Map<String, ArtifactService.Source> context,
                                      HistoryAccess withheld) {
        if (withheld.blocked().contains(message.getId())) {
            return new MessageEntry(LlmRole.ASSISTANT, "[Previous assistant output unavailable]",
                    null, null, null, null, null, null, null);
        }
        ArtifactService.Source source = null;
        String text = message.getContent();
        if (message.getRole() == MessageRole.ASSISTANT
                && (message.getToolCalls() == null || message.getToolCalls().isBlank())) {
            if (message.getId() != null) source = context.get(message.getId());
            String excerpt = source == null ? null : source.text();
            if (excerpt != null) {
                text = text == null || text.isBlank() ? excerpt : text + "\n" + excerpt;
            } else if (text == null || text.isBlank()) {
                text = "[Previous assistant output unavailable]";
            }
        }
        return new MessageEntry(LlmRole.valueOf(message.getRole().name()),
                text, message.getToolCallId(), message.getToolCalls(), null, null, null, null,
                source == null ? null : source.ranges()).withDependencies(
                        withheld.dependencies().getOrDefault(message.getId(), List.of()));
    }

    static List<MessageEntry> sanitizeToolHistory(List<MessageEntry> history) {
        return ToolCallIntegrity.sanitizeStored(history);
    }

}
