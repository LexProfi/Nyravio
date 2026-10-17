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

import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class ChatCompletionHandler {

    static final String CHAT_ID_KEY = "chat_id";
    static final long AUTO_TITLE_MIN_MESSAGES = 2;

    private static final Logger log =
            LoggerFactory.getLogger(ChatCompletionHandler.class);
    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    private final MessageService messageService;
    private final MessageRepository messageRepository;
    private final BackgroundTaskService backgroundTaskService;
    private final ThreadService threadService;

    public ChatCompletionHandler(MessageService messageService,
                                 MessageRepository messageRepository,
                                 BackgroundTaskService backgroundTaskService,
                                 ThreadService threadService) {
        this.messageService = messageService;
        this.messageRepository = messageRepository;
        this.backgroundTaskService = backgroundTaskService;
        this.threadService = threadService;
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
        String modelId = request.modelIdentifier();
        ResponseAccumulator accumulator = new ResponseAccumulator();

        return Flux.defer(() -> {
                    persistUserMessage(chatId, tenantId, ownerId, userContent);
                    return events;
                })
                .doOnNext(accumulator::observe)
                .doOnComplete(() -> VIRTUAL_EXECUTOR.submit(() -> {
                    TenantContext.set(tenantId);
                    try {
                        persistAssistantMessage(accumulator, chatId,
                                tenantId, ownerId, modelId);
                        triggerAutoTitleIfNeeded(chatId, tenantId,
                                ownerId, modelId);
                    } catch (Exception e) {
                        log.warn("Post-stream persistence failed "
                                + "(chatId={}): {}", chatId, e.getMessage());
                    } finally {
                        TenantContext.clear();
                    }
                }));
    }

    private void persistUserMessage(String chatId, String tenantId,
                                    String ownerId, String userContent) {
        if (userContent == null || userContent.isBlank()) {
            return;
        }
        try {
            messageService.createMessage(chatId, tenantId, ownerId,
                    MessageRole.USER, userContent, null,
                    null, null, null, null, null, null, null);
        } catch (Exception e) {
            log.warn("Failed to persist user message (chatId={}): {}",
                    chatId, e.getMessage());
        }
    }

    private void persistAssistantMessage(ResponseAccumulator accumulator,
                                         String chatId, String tenantId,
                                         String ownerId, String modelId) {
        if (!accumulator.hasContent()) {
            return;
        }
        messageService.createMessage(chatId, tenantId, ownerId,
                MessageRole.ASSISTANT, accumulator.getContent(), null,
                null, null, null, accumulator.getOutputTokens(),
                modelId,
                accumulator.getFinishReason() != null
                        ? accumulator.getFinishReason().name()
                                .toLowerCase(Locale.ROOT) : null,
                null);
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

    static String extractChatId(ChatCompletionRequest request) {
        Map<String, String> aux = request.auxiliaryFields();
        if (aux == null) {
            return null;
        }
        String chatId = aux.get(CHAT_ID_KEY);
        return (chatId != null && !chatId.isBlank()) ? chatId : null;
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
