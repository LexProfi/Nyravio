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

import ai.evacortex.nyravio.agent.AgentTaskService;
import ai.evacortex.nyravio.artifact.ArtifactDetectionOperator;
import ai.evacortex.nyravio.artifact.ArtifactService;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageAttachment;
import ai.evacortex.nyravio.chat.MessageAttachmentRepository;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class ChatCompletionHandler {

    static final String CHAT_ID_KEY = "chat_id";
    static final String FINISH_REASON_TOOL_CALL = "tool_call";
    static final int MAX_FILES_PER_MESSAGE = 10;
    static final long AUTO_TITLE_MIN_MESSAGES = 2;

    private static final Logger log =
            LoggerFactory.getLogger(ChatCompletionHandler.class);
    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    /** Exposed for orderly shutdown via {@code StaticExecutorShutdownHook}. */
    public static ExecutorService staticExecutor() { return VIRTUAL_EXECUTOR; }

    private final MessageService messageService;
    private final MessageRepository messageRepository;
    private final MessageAttachmentRepository attachmentRepository;
    private final FileUploadRepository fileUploadRepository;
    private final BackgroundTaskService backgroundTaskService;
    private final ThreadService threadService;
    private final ArtifactService artifactService;
    private final ArtifactDetectionOperator artifactDetector;
    private final EventPublisher eventPublisher;
    private final ToolExecutionProperties toolExecutionProperties;
    private TransactionTemplate persistenceTransaction;
    private ManagedConversationHistoryService managedHistory;
    private AgentTaskService agentTaskService;

    @Autowired
    public void configureManagedHistory(ManagedConversationHistoryService history) {
        this.managedHistory = history;
    }

    @Autowired
    public void configureAgentTaskService(AgentTaskService agentTaskService) {
        this.agentTaskService = agentTaskService;
    }

    /** Spring supplies the transaction boundary; tests constructing the handler directly
     * may omit it when they mock persistence. */
    @Autowired
    public void configurePersistenceTransaction(PlatformTransactionManager manager) {
        this.persistenceTransaction = new TransactionTemplate(manager);
    }

    public ChatCompletionHandler(MessageService messageService,
                                 MessageRepository messageRepository,
                                 MessageAttachmentRepository attachmentRepository,
                                 FileUploadRepository fileUploadRepository,
                                 BackgroundTaskService backgroundTaskService,
                                 ThreadService threadService,
                                 ArtifactService artifactService,
                                 ArtifactDetectionOperator artifactDetector,
                                 EventPublisher eventPublisher,
                                 ToolExecutionProperties toolExecutionProperties) {
        this.messageService = messageService;
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.backgroundTaskService = backgroundTaskService;
        this.threadService = threadService;
        this.artifactService = artifactService;
        this.artifactDetector = artifactDetector;
        this.eventPublisher = eventPublisher;
        this.toolExecutionProperties = toolExecutionProperties;
    }

    public Flux<StreamEvent> wrapWithPersistence(Flux<StreamEvent> events,
                                                  ChatCompletionRequest request,
                                                  String tenantId,
                                                  String ownerId) {
        String chatId = extractChatId(request);
        if (chatId == null) {
            return events;
        }

        String userContent = extractLastUserContent(request.messages());
        boolean priorUserPersisted = request.auxiliaryFields() != null
                && ("true".equals(request.auxiliaryFields().get(
                        "nyravio.verified_legacy_prefix"))
                    || "true".equals(request.auxiliaryFields().get(
                        "nyravio.prepared_user_persisted")));
        String modelId = request.modelIdentifier();
        String managedRequestId = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get("nyravio.request_id");
        String preparedUserMessageId = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get("nyravio.prepared_user_message_id");
        List<String> fileIds = extractFileIds(request);
        ResponseAccumulator accumulator = new ResponseAccumulator();
        ToolHistoryCollector toolCollector = new ToolHistoryCollector(
                toolExecutionProperties.maxCallsPerResponse());
        AtomicBoolean subscribed = new AtomicBoolean(false);

        return Flux.defer(() -> {
                    // An SSE response is a one-shot command, not a replayable
                    // cold observable. A second subscription would rerun the
                    // provider/tool loop and corrupt the shared accumulators.
                    if (!subscribed.compareAndSet(false, true)) {
                        return Flux.<StreamEvent>error(new IllegalStateException(
                                "Conversation completion cannot be subscribed twice"));
                    }
                    if (!priorUserPersisted) {
                        persistUserMessage(chatId, tenantId, ownerId,
                                userContent, fileIds);
                    }
                    // Managed turn attachment links were committed atomically
                    // with the reserved user message before streaming starts.
                    return artifactDetector.apply(events);
                })
                .doOnNext(event -> {
                    accumulator.observe(event);
                    toolCollector.observe(event);
                })
                // Do not signal SSE completion before durable assistant persistence.
                .concatWith(Mono.fromRunnable(() -> {
                    TenantContext.set(tenantId);
                    try {
                        FinishReason finalReason = accumulator.getFinishReason();
                        if (finalReason == FinishReason.ERROR
                                || finalReason == FinishReason.LIMIT_REACHED
                                || finalReason == FinishReason.CONTENT_FILTER
                                || (managedRequestId != null
                                    && (finalReason == null
                                        || finalReason == FinishReason.TOOL_CALL))) {
                            // A failed provider/tool loop must not publish a
                            // partial assistant branch as a completed answer.
                            // Managed-history failure handling restores the
                            // previous branch separately.
                            log.warn("Skipping assistant persistence after incomplete "
                                    + "generation (chatId={}, reason={})", chatId, finalReason);
                            return;
                        }
                        Runnable persistFinal = () -> {
                            // Acquire the thread lock in the same order as
                            // prepareTurn, BEFORE modifying messages/artifacts.
                            // Status, tool history and assistant will commit or
                            // roll back together under the transaction template.
                            if (managedRequestId != null && managedHistory != null) {
                                managedHistory.completeTurnOrThrow(managedRequestId,
                                        tenantId, ownerId);
                            } else {
                                // Non-managed path: acquire thread lock to serialize
                                // with activateBranch and prevent orphaned messages.
                                threadService.lockThreadForOwner(chatId, tenantId, ownerId);
                            }
                            // In agent mode, AgentTaskMessageProducer already
                            // persisted tool-call/result messages incrementally.
                            // Only persist the final assistant answer here.
                            boolean agentMode = accumulator.getAgentTaskId() != null;
                            String lastParentId = preparedUserMessageId;
                            if (!agentMode) {
                                lastParentId = persistToolIterations(toolCollector,
                                        chatId, tenantId, ownerId, modelId, lastParentId);
                            } else {
                                // Use the in-band parent ID published by
                                // AgentTaskOrchestrator after flushing intermediate
                                // messages. Falls back to preparedUserMessageId if the
                                // agent produced no intermediate messages.
                                String agentParent = accumulator.getAgentLastParentId();
                                lastParentId = agentParent != null
                                        ? agentParent : preparedUserMessageId;
                            }
                            String messageId = persistAssistantMessage(
                                    accumulator, chatId, tenantId,
                                    ownerId, modelId, lastParentId);
                            persistArtifacts(accumulator, chatId, tenantId,
                                    ownerId, messageId);
                        };
                        String agentTaskId = accumulator.getAgentTaskId();
                        // Track whether the final assistant message was
                        // actually persisted. Used to guard task completion.
                        final String[] finalMessageId = {null};
                        try {
                            if (persistenceTransaction != null) {
                                // One rollback boundary for assistant, tool history and artifacts.
                                persistenceTransaction.executeWithoutResult(tx -> {
                                    persistFinal.run();
                                });
                            } else {
                                persistFinal.run();
                            }
                            // If we reach here, persistence succeeded (no exception).
                            // Check if the assistant message was actually produced.
                            // The accumulator tells us whether there was content to save.
                            finalMessageId[0] = (accumulator.hasContent() || accumulator.hasArtifacts())
                                    ? "persisted" : null;
                        } catch (Exception ex) {
                            // Durable persistence failed. If this is an agent task, fail it
                            // so it never reaches COMPLETED with incomplete history.
                            if (agentTaskId != null && agentTaskService != null) {
                                try {
                                    agentTaskService.failTaskById(agentTaskId,
                                            "Final assistant message persistence failed");
                                } catch (Exception inner) {
                                    log.error("Could not fail agent task {} after persistence error",
                                            agentTaskId, inner);
                                }
                            }
                            throw ex;
                        }

                        // Agent task completion gate: only mark COMPLETED when the
                        // durable assistant message was actually committed. If
                        // persistAssistantMessage returned null (no content/artifacts),
                        // the task has no final answer and must not reach COMPLETED.
                        if (agentTaskId != null && agentTaskService != null) {
                            if (finalMessageId[0] != null) {
                                try {
                                    agentTaskService.completeTaskById(agentTaskId);
                                } catch (Exception ex) {
                                    log.error("Failed to complete agent task {} after "
                                            + "successful persistence", agentTaskId, ex);
                                }
                            } else {
                                log.warn("Agent task {} produced no final assistant "
                                        + "message — failing instead of completing", agentTaskId);
                                try {
                                    agentTaskService.failTaskById(agentTaskId,
                                            "No final assistant message persisted");
                                } catch (Exception ex) {
                                    log.error("Could not fail agent task {} after "
                                            + "empty persistence", agentTaskId, ex);
                                }
                            }
                        }

                        // Title and suggestions are not part of the durability gate.
                        try {
                            VIRTUAL_EXECUTOR.submit(() -> {
                                TenantContext.set(tenantId);
                                try {
                                    triggerAutoTitleIfNeeded(chatId, tenantId, ownerId, modelId);
                                    triggerFollowUpSuggestions(chatId, tenantId, ownerId, modelId);
                                } finally {
                                    TenantContext.clear();
                                }
                            });
                        } catch (RuntimeException e) {
                            // Metadata enrichment is best-effort. Do not emit a
                            // false stream failure after the answer committed.
                            log.warn("Post-completion enrichment unavailable: {}",
                                    e.getMessage());
                        }
                    } finally {
                        TenantContext.clear();
                    }
                }).subscribeOn(Schedulers.fromExecutor(VIRTUAL_EXECUTOR))
                        .then(Mono.<StreamEvent>empty()));
    }

    private void persistUserMessage(String chatId, String tenantId,
                                    String ownerId, String userContent,
                                    List<String> fileIds) {
        if (userContent == null || userContent.isBlank()) {
            return;
        }
        try {
            // Non-managed path: parent is the current tail of the active branch.
            String parentId = messageRepository
                    .findFirstByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(chatId)
                    .map(ChatMessage::getId).orElse(null);
            var message = messageService.createMessage(chatId, tenantId,
                    ownerId, MessageRole.USER, userContent, null,
                    null, null, parentId, null, null, null, null);
            persistAttachments(message.getId(), tenantId, ownerId, fileIds);
        } catch (Exception e) {
            log.error("Cannot start stream without persisting user message (chatId={})", chatId, e);
            throw new IllegalStateException("Failed to save user message", e);
        }
    }

    private void persistAttachments(String messageId, String tenantId,
                                    String ownerId, List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return;
        }
        Set<String> validFileIds = fileUploadRepository
                .findAllByIdInAndTenantIdAndOwnerIdAndStatus(
                        fileIds, tenantId, ownerId,
                        FileUploadStatus.READY)
                .stream()
                .map(FileUpload::getId)
                .collect(Collectors.toSet());

        List<MessageAttachment> attachments = new ArrayList<>();
        int order = 0;
        for (String fileId : fileIds) {
            if (!validFileIds.contains(fileId)) {
                log.warn("Skipping attachment: file {} not found or "
                        + "not owned by user", fileId);
                continue;
            }
            attachments.add(
                    new MessageAttachment(messageId, fileId, order++));
        }
        if (!attachments.isEmpty()) {
            attachmentRepository.saveAll(attachments);
        }
    }

    /**
     * Persists tool call/result messages, chaining parentMessageId through the
     * sequence. Returns the ID of the last persisted message so the final
     * assistant message can reference it as its parent.
     */
    private String persistToolIterations(ToolHistoryCollector collector,
                                         String chatId, String tenantId,
                                         String ownerId, String modelId,
                                         String parentId) {
        String currentParent = parentId;
        List<ToolHistoryCollector.ToolIteration> iterations =
                collector.getIterations();
        for (ToolHistoryCollector.ToolIteration iteration : iterations) {
            try {
                ChatMessage toolCallMsg = messageService.createMessage(chatId,
                        tenantId, ownerId, MessageRole.ASSISTANT, null, null,
                        iteration.toolCallsJson(), null, currentParent,
                        null, modelId, FINISH_REASON_TOOL_CALL, null);
                currentParent = toolCallMsg.getId();

                for (ToolHistoryCollector.ToolResultEntry result
                        : iteration.results()) {
                    ChatMessage toolResultMsg = messageService.createMessage(
                            chatId, tenantId, ownerId, MessageRole.TOOL,
                            result.content(), null, null,
                            result.toolCallId(), currentParent, null,
                            null, null, null);
                    currentParent = toolResultMsg.getId();
                }
            } catch (Exception e) {
                log.error("Failed to persist tool iteration (chatId={})", chatId, e);
                throw new IllegalStateException("Failed to save tool history", e);
            }
        }
        return currentParent;
    }

    private String persistAssistantMessage(ResponseAccumulator accumulator,
                                           String chatId, String tenantId,
                                           String ownerId, String modelId,
                                           String parentId) {
        if (!accumulator.hasContent() && !accumulator.hasArtifacts()) {
            return null;
        }
        String metadata = accumulator.getAgentTaskId() != null
                ? buildAgentMetadataJson(accumulator.getAgentTaskId())
                : null;
        ChatMessage message = messageService.createMessage(chatId, tenantId,
                ownerId, MessageRole.ASSISTANT,
                accumulator.getContent(), null,
                null, null, parentId, accumulator.getOutputTokens(),
                modelId,
                accumulator.getFinishReason() != null
                        ? accumulator.getFinishReason().name()
                                .toLowerCase(Locale.ROOT) : null,
                metadata);
        return message != null ? message.getId() : null;
    }

    private void persistArtifacts(ResponseAccumulator accumulator,
                                  String chatId, String tenantId,
                                  String ownerId, String messageId) {
        if (!accumulator.hasArtifacts()) return;
        for (var art : accumulator.getArtifacts()) {
            try {
                artifactService.saveArtifact(chatId, tenantId, ownerId,
                        messageId, art.artifactId(), art.type(),
                        art.title(), art.language(), art.content());
            } catch (Exception e) {
                log.error("Failed to persist artifact (artifactId={})", art.artifactId(), e);
                throw new IllegalStateException("Failed to save artifact", e);
            }
        }
    }

    private void triggerAutoTitleIfNeeded(String chatId, String tenantId,
                                          String ownerId, String modelId) {
        try {
            long messageCount = messageRepository.countByThreadIdAndTenantId(
                    chatId, tenantId);
            if (messageCount < AUTO_TITLE_MIN_MESSAGES) {
                return;
            }
            ChatThread thread = threadService.getThread(
                    chatId, tenantId, ownerId);
            if (thread.getTitle() != null
                    && !thread.getTitle().isBlank()) {
                return;
            }
            backgroundTaskService.generateTitleSync(
                    chatId, tenantId, ownerId, modelId);
        } catch (Exception e) {
            log.warn("Auto-title trigger failed (chatId={}): {}",
                    chatId, e.getMessage());
        }
    }

    private void triggerFollowUpSuggestions(String chatId,
                                               String tenantId,
                                               String ownerId,
                                               String modelId) {
        try {
            List<String> suggestions = backgroundTaskService
                    .generateFollowUpSuggestions(
                            chatId, tenantId, ownerId, modelId);
            if (!suggestions.isEmpty()) {
                eventPublisher.publish(tenantId,
                        "thread.suggestions_generated",
                        Map.of("threadId", chatId,
                                "suggestions", suggestions),
                        EventTarget.forUser(ownerId));
            }
        } catch (Exception e) {
            log.warn("Follow-up suggestions failed (chatId={}): {}",
                    chatId, e.getMessage());
        }
    }

    private static String buildAgentMetadataJson(String taskId) {
        StringBuilder sb = new StringBuilder(64);
        sb.append("{\"taskId\":\"");
        for (int i = 0; i < taskId.length(); i++) {
            char c = taskId.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT,
                                "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append("\",\"agentMode\":true}");
        return sb.toString();
    }

    static String extractChatId(ChatCompletionRequest request) {
        Map<String, String> aux = request.auxiliaryFields();
        if (aux == null) {
            return null;
        }
        String chatId = aux.get(CHAT_ID_KEY);
        return (chatId != null && !chatId.isBlank()) ? chatId : null;
    }

    static List<String> extractFileIds(ChatCompletionRequest request) {
        Map<String, String> aux = request.auxiliaryFields();
        if (aux == null) {
            return List.of();
        }
        String raw = aux.get("file_ids");
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> ids = new LinkedHashSet<>(
                Arrays.stream(raw.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toList()
        ).stream().toList();
        if (ids.size() > MAX_FILES_PER_MESSAGE) {
            return ids.subList(0, MAX_FILES_PER_MESSAGE);
        }
        return ids;
    }

    static String extractLastUserContent(List<MessageEntry> messages) {
        if (messages == null) {
            return null;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageEntry entry = messages.get(i);
            if (entry.role() == LlmRole.USER
                    && entry.content() != null
                    && !entry.content().isBlank()) {
                return entry.content();
            }
        }
        return null;
    }
}
