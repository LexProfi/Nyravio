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
package ai.evacortex.nyravio.task;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.CompletionService;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.SamplingParameters;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class BackgroundTaskService {

    static final double DEFAULT_TEMPERATURE = 0.3;
    static final int FIRST_MESSAGES_PAGE_SIZE = 2;
    static final int FOLLOW_UP_CONTEXT_PAGE_SIZE = 6;
    static final int FALLBACK_TITLE_MAX_LENGTH =
            TitleOutputParser.TITLE_MAX_LENGTH;

    private static final Logger log =
            LoggerFactory.getLogger(BackgroundTaskService.class);
    private static final ExecutorService VIRTUAL_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    private final CompletionService completionService;
    private final AdminConfigService adminConfigService;
    private final ThreadService threadService;
    private final MessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final EventPublisher eventPublisher;

    public BackgroundTaskService(CompletionService completionService,
                                 AdminConfigService adminConfigService,
                                 ThreadService threadService,
                                 MessageRepository messageRepository,
                                 ObjectMapper objectMapper,
                                 EventPublisher eventPublisher) {
        this.completionService = completionService;
        this.adminConfigService = adminConfigService;
        this.threadService = threadService;
        this.messageRepository = messageRepository;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    public String generateTitleSync(String threadId, String tenantId,
                                    String ownerId, String chatModelId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.autoTitlingEnabled()) {
            return null;
        }

        List<ChatMessage> messages = messageRepository
                .findAllByThreadIdOrderByCreatedAtAsc(
                        threadId,
                        PageRequest.of(0, FIRST_MESSAGES_PAGE_SIZE))
                .getContent();

        if (messages.isEmpty()) {
            return null;
        }

        String conversationContent = buildContentForTitleGeneration(messages);
        if (conversationContent == null) {
            return null;
        }

        String modelId = resolveModel(config, chatModelId);
        if (modelId == null) {
            return null;
        }

        String rawTitle = callLlmForTitle(config, modelId, conversationContent);
        if (rawTitle == null || rawTitle.isBlank()) {
            String firstUserContent =
                    extractFirstUserContent(messages);
            rawTitle = fallbackTitle(
                    firstUserContent != null
                            ? firstUserContent : conversationContent);
        }

        String title = TitleOutputParser.parse(rawTitle, objectMapper);

        if (title != null) {
            threadService.updateThread(threadId, tenantId, ownerId,
                    title, null, null, null, null);
            try {
                eventPublisher.publish(tenantId, "thread.title_updated",
                        Map.of("threadId", threadId, "title", title),
                        EventTarget.forUser(ownerId));
            } catch (RuntimeException ignored) {
                // event publishing is fire-and-forget — must not fail title update
            }
        }

        return title;
    }

    public void generateTitleAsync(String threadId, String tenantId,
                                   String ownerId, String chatModelId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "tenantId must not be null or blank");
        }

        VIRTUAL_EXECUTOR.submit(() -> {
            TenantContext.set(tenantId);
            try {
                ChatThread thread = threadService.getThread(
                        threadId, tenantId, ownerId);
                if (thread.getTitle() != null
                        && !thread.getTitle().isBlank()) {
                    return;
                }
                generateTitleSync(threadId, tenantId, ownerId, chatModelId);
            } catch (Exception e) {
                log.warn("Async title generation failed (threadId={}): {}",
                        threadId, e.getMessage());
            } finally {
                TenantContext.clear();
            }
        });
    }

    public List<String> generateFollowUpSuggestions(
            String threadId, String tenantId,
            String ownerId, String chatModelId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.followUpSuggestionsEnabled()) {
            return List.of();
        }

        List<ChatMessage> recentDesc = messageRepository
                .findAllByThreadIdOrderByCreatedAtDesc(
                        threadId,
                        PageRequest.of(0, FOLLOW_UP_CONTEXT_PAGE_SIZE))
                .getContent();

        if (recentDesc.isEmpty()) {
            return List.of();
        }

        List<ChatMessage> messages = new ArrayList<>(recentDesc);
        Collections.reverse(messages);

        String conversationContent =
                buildContentForFollowUp(messages);
        if (conversationContent == null) {
            return List.of();
        }

        String modelId = resolveModel(config, chatModelId);
        if (modelId == null) {
            return List.of();
        }

        String rawOutput = callLlmForFollowUp(
                config, modelId, conversationContent);
        return FollowUpOutputParser.parse(rawOutput, objectMapper);
    }

    private String callLlmForFollowUp(BackgroundTaskConfig config,
                                       String modelId,
                                       String userContent) {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM,
                        config.followUpGenerationPrompt(), null, null),
                new MessageEntry(LlmRole.USER,
                        userContent, null, null));

        ChatCompletionRequest request = new ChatCompletionRequest(
                modelId, messages, true,
                new SamplingParameters(DEFAULT_TEMPERATURE,
                        null, null, null, null, null),
                config.followUpSuggestionMaxOutputTokens(),
                null, null, null, null, null, null);

        try {
            return completionService.complete(request)
                    .ofType(StreamEvent.ContentDelta.class)
                    .map(StreamEvent.ContentDelta::text)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining())
                    .block(Duration.ofSeconds(
                            config.syncTimeoutSeconds()));
        } catch (Exception e) {
            log.warn("LLM follow-up generation call failed: {}",
                    e.getMessage());
            return null;
        }
    }

    private String callLlmForTitle(BackgroundTaskConfig config,
                                   String modelId,
                                   String userContent) {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM,
                        config.titleGenerationPrompt(), null, null),
                new MessageEntry(LlmRole.USER,
                        userContent, null, null));

        ChatCompletionRequest request = new ChatCompletionRequest(
                modelId, messages, true,
                new SamplingParameters(DEFAULT_TEMPERATURE,
                        null, null, null, null, null),
                config.titleMaxOutputTokens(),
                null, null, null, null, null, null);

        try {
            return completionService.complete(request)
                    .ofType(StreamEvent.ContentDelta.class)
                    .map(StreamEvent.ContentDelta::text)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining())
                    .block(Duration.ofSeconds(config.syncTimeoutSeconds()));
        } catch (Exception e) {
            log.warn("LLM title generation call failed: {}", e.getMessage());
            return null;
        }
    }

    static String buildContentForTitleGeneration(
            List<ChatMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage msg : messages) {
            if (msg.getContent() != null && !msg.getContent().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append("\n\n");
                }
                sb.append(msg.getContent());
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    static String buildContentForFollowUp(List<ChatMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage msg : messages) {
            if (msg.getRole() != MessageRole.USER
                    && msg.getRole() != MessageRole.ASSISTANT) {
                continue;
            }
            if (msg.getContent() != null && !msg.getContent().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append("\n\n");
                }
                String roleLabel = msg.getRole() == MessageRole.USER
                        ? "User" : "Assistant";
                sb.append(roleLabel).append(": ").append(msg.getContent());
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    static String extractFirstUserContent(List<ChatMessage> messages) {
        for (ChatMessage msg : messages) {
            if (msg.getRole() == MessageRole.USER
                    && msg.getContent() != null
                    && !msg.getContent().isBlank()) {
                return msg.getContent();
            }
        }
        return null;
    }

    static String resolveModel(BackgroundTaskConfig config,
                               String chatModelId) {
        if (config.localTaskModel() != null) {
            return config.localTaskModel();
        }
        if (config.externalTaskModel() != null) {
            return config.externalTaskModel();
        }
        return chatModelId;
    }

    static String fallbackTitle(String userContent) {
        if (userContent == null || userContent.isBlank()) {
            return null;
        }
        String trimmed = userContent.strip();
        if (trimmed.length() > FALLBACK_TITLE_MAX_LENGTH) {
            return trimmed.substring(0, FALLBACK_TITLE_MAX_LENGTH);
        }
        return trimmed;
    }
}
