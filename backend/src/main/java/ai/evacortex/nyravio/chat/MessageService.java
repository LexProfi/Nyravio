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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.agent.AgentTaskRepository;
import ai.evacortex.nyravio.agent.TaskState;
import ai.evacortex.nyravio.search.MessageEmbeddingService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageService.class);
    static final int MAX_CONTENT_LENGTH = 100_000;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 200;
    private static final String DEFAULT_CONTENT_TYPE = "text/plain";

    private final MessageRepository messageRepository;
    private final MessageVersionRepository versionRepository;
    private final ThreadService threadService;
    private final ChatProperties chatProperties;
    private final AuditService auditService;
    private final MessageEmbeddingService messageEmbeddingService;
    private ChatTurnRequestRepository turnRequests;
    private AgentTaskRepository agentTasks;

    public MessageService(MessageRepository messageRepository,
                          MessageVersionRepository versionRepository,
                          ThreadService threadService,
                          ChatProperties chatProperties,
                          AuditService auditService,
                          MessageEmbeddingService messageEmbeddingService) {
        this.messageRepository = messageRepository;
        this.versionRepository = versionRepository;
        this.threadService = threadService;
        this.chatProperties = chatProperties;
        this.auditService = auditService;
        this.messageEmbeddingService = messageEmbeddingService;
    }

    @Autowired
    public void configureTurnRequests(ChatTurnRequestRepository turnRequests) {
        this.turnRequests = turnRequests;
    }

    @Autowired
    public void configureAgentTasks(AgentTaskRepository agentTasks) {
        this.agentTasks = agentTasks;
    }

    /**
     * Public user-message creation must coordinate with the managed turn lock.
     * Internal LLM persistence continues to use createMessage().
     */
    @Transactional
    public ChatMessage createManualUserMessage(String threadId, String tenantId,
                                                String ownerId, String content,
                                                String contentType) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("User message cannot be empty");
        }
        threadService.lockThreadForOwner(threadId, tenantId, ownerId);
        rejectConcurrentTurn(threadId);
        return createMessage(threadId, tenantId, ownerId,
                MessageRole.USER, content, contentType,
                null, null, null, null, null, null, null);
    }

    private static final List<TaskState> ACTIVE_AGENT_STATES =
            List.of(TaskState.QUEUED, TaskState.RUNNING, TaskState.WAITING_FOR_APPROVAL);

    private void rejectConcurrentTurn(String threadId) {
        if (turnRequests != null && turnRequests
                .findFirstByThreadIdAndStatusOrderByCreatedAtDesc(
                        threadId, "IN_PROGRESS").isPresent()) {
            throw new IllegalStateException(
                    "Conversation is generating; retry the edit after completion");
        }
        if (agentTasks != null
                && agentTasks.existsByThreadIdAndStateIn(threadId, ACTIVE_AGENT_STATES)) {
            throw new IllegalStateException(
                    "Agent task is running; retry the edit after completion");
        }
    }

    @Transactional
    public ChatMessage createMessage(String threadId, String tenantId, String ownerId,
                                     MessageRole role, String content, String contentType,
                                     String toolCalls, String toolCallId,
                                     String parentMessageId, Integer tokenCount,
                                     String modelId, String finishReason, String metadata) {
        ChatThread thread = threadService.getThreadForOwner(threadId, tenantId, ownerId);

        if (content != null && content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                    "Message content exceeds maximum length of " + MAX_CONTENT_LENGTH);
        }

        if (parentMessageId != null && !parentMessageId.isBlank()) {
            messageRepository.findByIdAndThreadId(parentMessageId, threadId)
                    .filter(parent -> tenantId.equals(parent.getTenantId()))
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Parent message does not belong to this conversation"));
        }

        String resolvedContentType = contentType != null ? contentType : DEFAULT_CONTENT_TYPE;

        ChatMessage message = new ChatMessage(threadId, tenantId, role,
                content, resolvedContentType);
        message.setToolCalls(toolCalls);
        message.setToolCallId(toolCallId);
        message.setParentMessageId(parentMessageId);
        message.setTokenCount(tokenCount);
        message.setModelId(modelId);
        message.setFinishReason(finishReason);
        message.setMetadata(metadata);

        ChatMessage saved = messageRepository.save(message);

        if (role == MessageRole.USER && thread.initializeTitle(content)) {
            threadService.publishTitle(thread);
        }
        if (role == MessageRole.ASSISTANT && (toolCalls == null || toolCalls.isBlank())
                && finishReason != null && !finishReason.equals("tool_call")) {
            threadService.changeUnreadAnswer(thread, saved.getId());
        }
        thread.setActiveHeadMessageId(saved.getId());
        thread.setUpdatedAt(Instant.now());

        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED,
                        AuditResourceType.MESSAGE)
                .actorId(ownerId)
                .resourceId(saved.getId())
                .details("{\"threadId\":\"" + escapeJson(threadId)
                        + "\",\"role\":\"" + role.name() + "\"}")
                .build());

        log.info("Message created (id={}, threadId={}, role={}, tenant={})",
                saved.getId(), threadId, role, tenantId);

        if (role == MessageRole.USER || role == MessageRole.ASSISTANT) {
            String savedId = saved.getId();
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(
                        new TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                try {
                                    messageEmbeddingService.embedAsync(savedId, tenantId);
                                } catch (Exception e) {
                                    log.error("afterCommit embedAsync failed for message {}", savedId, e);
                                }
                            }
                        });
            } else {
                messageEmbeddingService.embedAsync(savedId, tenantId);
            }
        }

        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ChatMessage> listMessages(String threadId, String tenantId,
                                          String ownerId, Pageable pageable) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);

        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        boolean newestFirst = pageable.getSort().getOrderFor("createdAt") != null
                && pageable.getSort().getOrderFor("createdAt").isDescending();
        return newestFirst
                ? messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(threadId, capped)
                : messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(threadId, capped);
    }

    @Transactional(readOnly = true)
    public Page<ChatMessage> pageContaining(String threadId, String tenantId, String ownerId,
                                             String messageId, Pageable pageable) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);
        var target = messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> tenantId.equals(m.getTenantId()) && !m.isTruncated())
                .orElseThrow(MessageNotFoundException::new);
        int size = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE).getPageSize();
        long newer = messageRepository.countNewer(threadId, tenantId, target.getCreatedAt(), messageId);
        return messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                threadId, PageRequest.of(Math.toIntExact(newer / size), size));
    }

    // Input is the already authorized message page. Alternatives never expose their bodies.
    Map<String, List<String>> siblingIdsByParent(String threadId, String tenantId,
                                                 java.util.Set<String> messageIds) {
        Map<String, List<String>> groups = new HashMap<>();
        if (!messageIds.isEmpty()) {
            for (Object[] row : messageRepository.siblingIds(threadId, tenantId, messageIds)) {
                groups.computeIfAbsent((String) row[0], key -> new ArrayList<>()).add((String) row[1]);
            }
        }
        return groups;
    }

    @Transactional
    public ChatMessage editMessage(String tenantId, String ownerId,
                                   String threadId, String messageId,
                                   String newContent) {
        ChatThread thread = threadService.lockThreadForOwner(threadId, tenantId, ownerId);
        rejectConcurrentTurn(threadId);

        ChatMessage message = messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        if (message.getRole() != MessageRole.USER || message.isTruncated()) {
            throw new IllegalArgumentException("Only active user messages can be edited");
        }

        if (newContent == null || newContent.isBlank()) {
            throw new IllegalArgumentException("Edited user message cannot be empty");
        }
        if (newContent.length() > chatProperties.maxEditContentLength()) {
            throw new IllegalArgumentException(
                    "Edit content exceeds maximum length of "
                            + chatProperties.maxEditContentLength());
        }

        int nextVersion = versionRepository.countByMessageId(messageId) + 1;
        MessageVersion version = new MessageVersion(
                messageId, message.getContent(), nextVersion);
        versionRepository.save(version);

        // Bulk-truncate dependent assistant/tool turns that follow this
        // message, without loading the entire conversation into memory.
        messageRepository.truncateMessagesAfter(
                threadId, message.getCreatedAt(), message.getId());

        // After truncation the edited message is the new active-branch tail.
        if (thread.getUnreadAnswerId() != null && !thread.getUnreadAnswerId().equals(messageId)
                && !messageRepository.existsByThreadIdAndIdAndTruncatedFalse(threadId, thread.getUnreadAnswerId())) {
            threadService.changeUnreadAnswer(thread, null);
        }
        thread.setActiveHeadMessageId(messageId);
        thread.setUpdatedAt(Instant.now());
        message.setContent(newContent);
        message.setEdited(true);
        message.setEditCount(message.getEditCount() + 1);
        message.setEmbedding(null);
        ChatMessage saved = messageRepository.save(message);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.MESSAGE_EDITED,
                        AuditResourceType.MESSAGE)
                .actorId(ownerId)
                .resourceId(messageId)
                .details("{\"threadId\":\"" + escapeJson(threadId)
                        + "\",\"version\":" + nextVersion + "}")
                .build());

        log.info("Message edited (id={}, threadId={}, version={}, tenant={})",
                messageId, threadId, nextVersion, tenantId);

        triggerReEmbed(saved.getId(), tenantId);
        return saved;
    }

    @Transactional
    public ChatMessage patchContent(String tenantId, String ownerId,
                                    String threadId, String messageId,
                                    String newContent) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);

        ChatMessage message = messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        if (message.getRole() != MessageRole.ASSISTANT || message.isTruncated()) {
            throw new IllegalArgumentException(
                    "Only active assistant messages can be patched");
        }

        if (newContent == null || newContent.isBlank()) {
            throw new IllegalArgumentException("Patched content cannot be empty");
        }
        if (newContent.length() > chatProperties.maxEditContentLength()) {
            throw new IllegalArgumentException(
                    "Content exceeds maximum length of "
                            + chatProperties.maxEditContentLength());
        }

        int nextVersion = versionRepository.countByMessageId(messageId) + 1;
        MessageVersion version = new MessageVersion(
                messageId, message.getContent(), nextVersion);
        versionRepository.save(version);

        message.setContent(newContent);
        message.setEdited(true);
        message.setEditCount(message.getEditCount() + 1);
        message.setEmbedding(null);
        ChatMessage saved = messageRepository.save(message);

        auditService.record(AuditEntry.builder(tenantId,
                        AuditAction.MESSAGE_EDITED,
                        AuditResourceType.MESSAGE)
                .actorId(ownerId)
                .resourceId(messageId)
                .details("{\"threadId\":\"" + escapeJson(threadId)
                        + "\",\"version\":" + nextVersion
                        + ",\"type\":\"inline_patch\"}")
                .build());

        log.info("Assistant message patched (id={}, threadId={}, version={}, tenant={})",
                messageId, threadId, nextVersion, tenantId);

        triggerReEmbed(saved.getId(), tenantId);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<MessageVersionResponse> getMessageVersions(String tenantId, String ownerId,
                                                            String threadId, String messageId) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);

        messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        return versionRepository.findAllByMessageIdOrderByVersionNumberDesc(
                        messageId, PageRequest.of(0, 200))
                .stream()
                .map(MessageVersionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChatMessage> getSiblings(String tenantId, String ownerId,
                                         String threadId, String parentMessageId) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);
        if (parentMessageId == null) {
            return messageRepository.findRootMessagesByThreadId(
                    threadId, PageRequest.of(0, 100));
        }
        return messageRepository
                .findAllByThreadIdAndParentMessageIdOrderByCreatedAtAsc(
                        threadId, parentMessageId, PageRequest.of(0, 100));
    }

    /**
     * Looks up the message by ID, determines its parentMessageId, and
     * returns all siblings (messages sharing the same parent).
     * For root-level messages (parentMessageId == null), returns all root messages.
     */
    @Transactional(readOnly = true)
    public List<ChatMessage> getSiblingsOf(String tenantId, String ownerId,
                                            String threadId, String messageId) {
        threadService.getThreadForOwner(threadId, tenantId, ownerId);
        ChatMessage message = messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);
        return getSiblings(tenantId, ownerId, threadId, message.getParentMessageId());
    }

    @Transactional
    public void setActiveGeneration(String tenantId, String threadId,
                                    String messageId, boolean active) {
        ChatMessage message = messageRepository.findByIdAndThreadId(messageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        message.setActiveGeneration(active);
        messageRepository.save(message);
    }

    @Transactional
    public void clearActiveGenerations(String tenantId, String threadId) {
        messageRepository.clearActiveGenerations(threadId, tenantId);
    }

    @Transactional(readOnly = true)
    public Page<ChatMessage> listMessagesByThreadId(String threadId,
                                                     String tenantId,
                                                     Pageable pageable) {
        // Defense-in-depth: verify the thread belongs to the expected tenant
        // even though the controller already checked via getThreadByShareId.
        threadService.verifyThreadTenant(threadId, tenantId);

        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        boolean newestFirst = pageable.getSort().getOrderFor("createdAt") != null
                && pageable.getSort().getOrderFor("createdAt").isDescending();
        // Shared threads must expose exactly the same active branch as their owner.
        // Filtering after pagination can disclose archived alternatives and
        // produces inconsistent totalPages/totalElements metadata.
        return newestFirst
                ? messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(threadId, capped)
                : messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(threadId, capped);
    }

    /**
     * Lists messages visible in a shared (public) thread view.
     * Excludes SYSTEM and TOOL messages — only USER and ASSISTANT
     * roles are appropriate for unauthenticated shared access.
     * Filtering is done in SQL so pagination metadata is accurate.
     */
    @Transactional(readOnly = true)
    public Page<ChatMessage> listSharedMessagesByThreadId(String threadId,
                                                           String tenantId,
                                                           Pageable pageable) {
        threadService.verifyThreadTenant(threadId, tenantId);

        Pageable capped = capPageSize(pageable, MAX_PAGE_SIZE, DEFAULT_PAGE_SIZE);
        List<MessageRole> publicRoles = List.of(MessageRole.USER, MessageRole.ASSISTANT);
        boolean newestFirst = pageable.getSort().getOrderFor("createdAt") != null
                && pageable.getSort().getOrderFor("createdAt").isDescending();
        return newestFirst
                ? messageRepository.findAllByThreadIdAndTruncatedFalseAndRoleInOrderByCreatedAtDescIdDesc(
                        threadId, publicRoles, capped)
                : messageRepository.findAllByThreadIdAndTruncatedFalseAndRoleInOrderByCreatedAtAscIdAsc(
                        threadId, publicRoles, capped);
    }

    /**
     * Switch the active conversation branch to the given sibling message.
     * Truncates the current branch from the branch-point onward,
     * then walks the target's descendant chain and un-truncates it.
     */
    @Transactional
    public void activateBranch(String tenantId, String ownerId,
                               String threadId, String targetMessageId) {
        ChatThread thread = threadService.lockThreadForOwner(threadId, tenantId, ownerId);
        rejectConcurrentTurn(threadId);

        ChatMessage target = messageRepository.findByIdAndThreadId(targetMessageId, threadId)
                .filter(m -> m.getTenantId().equals(tenantId))
                .orElseThrow(MessageNotFoundException::new);

        String parentId = target.getParentMessageId();

        // Walk UP from the target to the root, collecting all ancestor IDs.
        // Each ancestor's parentMessageId is needed to continue the walk, so
        // the traversal is inherently sequential; we accumulate the IDs and
        // issue a single untruncateMessages call with the full set at the end.
        List<String> ancestors = new ArrayList<>();
        String ancestorId = parentId;
        while (ancestorId != null) {
            ChatMessage ancestor = messageRepository.findByIdAndThreadId(ancestorId, threadId)
                    .filter(m -> m.getTenantId().equals(tenantId))
                    .orElseThrow(MessageNotFoundException::new);
            ancestors.add(ancestor.getId());
            ancestorId = ancestor.getParentMessageId();
        }

        // Collect the chain: target + latest descendant at each level.
        // Uses a targeted single-row query per level instead of loading all
        // siblings, eliminating the risk of silent truncation for messages
        // with many regenerations/continuations.
        List<String> descendants = new ArrayList<>();
        String currentId = target.getId();
        while (true) {
            // Prefer non-truncated (active branch) children, then most recent.
            // This avoids the nondeterministic UUID string tiebreaker.
            var children = messageRepository
                    .findChildrenPreferringActive(threadId, currentId,
                            PageRequest.of(0, 1));
            if (children.isEmpty()) break;
            ChatMessage preferred = children.getFirst();
            descendants.add(preferred.getId());
            currentId = preferred.getId();
        }

        // Full chain to un-truncate: ancestors (root → parent) + target + descendants.
        List<String> chain = new ArrayList<>(ancestors.size() + 1 + descendants.size());
        chain.addAll(ancestors);
        chain.add(target.getId());
        chain.addAll(descendants);

        if (parentId != null) {
            ChatMessage parent = messageRepository.findByIdAndThreadId(parentId, threadId)
                    .filter(m -> m.getTenantId().equals(tenantId))
                    .orElseThrow(MessageNotFoundException::new);
            // Truncate all messages after the branch point
            messageRepository.truncateMessagesAfter(threadId, parent.getCreatedAt(), parent.getId());
        } else {
            // Root message branch switch: truncate everything, then restore target chain.
            messageRepository.truncateMessagesAfter(threadId, Instant.EPOCH, "");
        }

        // Un-truncate the full ancestor + target + descendant chain
        messageRepository.untruncateMessages(threadId, chain);

        // Persist the new active-branch head on the thread row.
        if (thread.getUnreadAnswerId() != null && !chain.contains(thread.getUnreadAnswerId())) {
            threadService.changeUnreadAnswer(thread, null);
        }
        thread.setActiveHeadMessageId(chain.getLast());
        thread.setUpdatedAt(Instant.now());

        auditService.record(AuditEntry.builder(tenantId, AuditAction.BRANCH_SWITCHED,
                        AuditResourceType.MESSAGE)
                .actorId(ownerId)
                .resourceId(targetMessageId)
                .details("{\"threadId\":\"" + escapeJson(threadId)
                        + "\",\"chainSize\":" + chain.size() + "}")
                .build());

        log.info("Branch activated (target={}, threadId={}, chainSize={}, tenant={})",
                targetMessageId, threadId, chain.size(), tenantId);
    }

    private static Pageable capPageSize(Pageable pageable, int max, int defaultSize) {
        int size = pageable.getPageSize();
        if (size > max) {
            size = defaultSize;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }

    private void triggerReEmbed(String messageId, String tenantId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            try {
                                messageEmbeddingService.reEmbedAsync(messageId, tenantId);
                            } catch (Exception e) {
                                log.error("afterCommit reEmbedAsync failed for message {}", messageId, e);
                            }
                        }
                    });
        } else {
            messageEmbeddingService.reEmbedAsync(messageId, tenantId);
        }
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
