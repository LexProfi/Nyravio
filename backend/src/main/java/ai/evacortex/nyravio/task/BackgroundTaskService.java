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
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.CompletionService;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.llm.SamplingParameters;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class BackgroundTaskService implements ai.evacortex.nyravio.llm.PostStreamEnrichment {

    static final double DEFAULT_TEMPERATURE = 0.3;
    static final int FIRST_MESSAGES_PAGE_SIZE = 2;
    static final int FOLLOW_UP_CONTEXT_PAGE_SIZE = 6;
    static final int FALLBACK_TITLE_MAX_LENGTH =
            TitleOutputParser.TITLE_MAX_LENGTH;
    static final String FALLBACK_EMOJI = EmojiOutputParser.FALLBACK_EMOJI;

    private static final Logger log =
            LoggerFactory.getLogger(BackgroundTaskService.class);

    private final UserRepository users;
    private final Executor tenantExecutor;
    private final CompletionService completionService;
    private final AdminConfigService adminConfigService;
    private final ThreadService threadService;
    private final MessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final EventPublisher eventPublisher;

    public BackgroundTaskService(
            @Qualifier("tenantTaskExecutor") Executor tenantExecutor,
            CompletionService completionService,
            AdminConfigService adminConfigService,
            ThreadService threadService,
            MessageRepository messageRepository,
            ObjectMapper objectMapper,
            EventPublisher eventPublisher,
            UserRepository users) {
        this.users = users;
        this.tenantExecutor = tenantExecutor;
        this.completionService = completionService;
        this.adminConfigService = adminConfigService;
        this.threadService = threadService;
        this.messageRepository = messageRepository;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    public String generateTitleSync(String threadId, String tenantId,
                                    String ownerId, String chatModelId) {
        if (!TenantContext.require().equals(tenantId)) return null;
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.autoTitlingEnabled()) {
            return null;
        }

        List<ChatMessage> messages = messageRepository
                .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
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

        String rawTitle = callLlm(config.titleGenerationPrompt(),
                config.titleMaxOutputTokens(), conversationContent,
                config.syncTimeoutSeconds(), modelId, "title generation", tenantId, ownerId, threadId);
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

        var context = AsyncContextSnapshot.captureRequiringTenant();
        if (!tenantId.equals(context.tenantId())) {
            throw new IllegalArgumentException("Title tenant mismatch");
        }
        tenantExecutor.execute(context.wrap(() -> {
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
                        threadId, e.getClass().getSimpleName());
            }
        }));
    }

    public List<String> generateFollowUpSuggestions(
            String threadId, String tenantId,
            String ownerId, String chatModelId) {
        if (!TenantContext.require().equals(tenantId)) return List.of();
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.followUpSuggestionsEnabled()) {
            return List.of();
        }

        List<ChatMessage> recentDesc = messageRepository
                .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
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

        String rawOutput = callLlm(config.followUpGenerationPrompt(),
                config.followUpSuggestionMaxOutputTokens(),
                conversationContent, config.syncTimeoutSeconds(),
                modelId, "follow-up generation", tenantId, ownerId, threadId);
        return FollowUpOutputParser.parse(rawOutput, objectMapper);
    }

    Optional<String> suggestEmojiForMessage(String messageId, String tenantId, String ownerId) {
        return messageRepository.findById(messageId)
                .filter(message -> message.getTenantId().equals(tenantId))
                .map(message -> {
                    ChatThread thread = threadService.getThread(message.getThreadId(), tenantId, ownerId);
                    return generateEmojiReaction(message.getContent(), tenantId, ownerId, thread.getModelId(), message.getThreadId());
                });
    }

    public String generateEmojiReaction(String messageText,
                                       String tenantId,
                                       String ownerId, String chatModelId, String threadId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (messageText == null || messageText.isBlank()) {
            return FALLBACK_EMOJI;
        }

        String modelId = resolveModel(config, chatModelId);
        if (modelId == null) {
            return FALLBACK_EMOJI;
        }

        String rawOutput = callLlm(config.emojiGenerationPrompt(),
                config.defaultMaxOutputTokens(), messageText,
                config.syncTimeoutSeconds(), modelId,
                "emoji generation", tenantId, ownerId, threadId);
        String emoji = EmojiOutputParser.parse(rawOutput);
        return emoji != null ? emoji : FALLBACK_EMOJI;
    }

    public String generateAutocomplete(String userInput,
                                       String tenantId,
                                       String ownerId, String chatModelId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.autocompleteEnabled()) {
            return null;
        }

        if (userInput == null || userInput.isBlank()) {
            return null;
        }

        String truncatedInput = userInput;
        int maxLen = config.autocompleteMaxInputLength();
        if (maxLen > 0 && userInput.length() > maxLen) {
            truncatedInput = userInput.substring(
                    userInput.length() - maxLen);
        }

        String modelId = resolveModel(config, chatModelId);
        if (modelId == null) {
            return null;
        }

        String rawOutput = callLlm(
                config.autocompleteGenerationPrompt(),
                config.autocompleteMaxOutputTokens(), truncatedInput,
                config.syncTimeoutSeconds(), modelId,
                "autocomplete", tenantId, ownerId, null);
        return AutocompleteOutputParser.parse(rawOutput);
    }

    public String generateImagePrompt(String userDescription,
                                      String tenantId,
                                      String ownerId, String chatModelId, String threadId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);

        if (userDescription == null || userDescription.isBlank()) {
            return null;
        }

        String modelId = resolveModel(config, chatModelId);
        if (modelId == null) {
            return null;
        }

        String rawOutput = callLlm(
                config.imagePromptGenerationPrompt(),
                config.defaultMaxOutputTokens(), userDescription,
                config.syncTimeoutSeconds(), modelId,
                "image prompt generation", tenantId, ownerId, threadId);
        return ImagePromptOutputParser.parse(rawOutput);
    }

    public boolean isAutocompleteEnabled() {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);
        return config.autocompleteEnabled();
    }

    public String getVoiceModeSystemPrompt(String tenantId) {
        BackgroundTaskConfig config = BackgroundTaskConfig.resolve(
                adminConfigService, objectMapper);
        return config.voiceModePromptOverride();
    }

    private String callLlm(String systemPrompt, int maxOutputTokens,
                            String userContent, int timeoutSeconds,
                            String modelId, String taskLabel,
                            String tenantId, String ownerId, String threadId) {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM,
                        systemPrompt, null, null),
                new MessageEntry(LlmRole.USER,
                        userContent, null, null));

        try {
            if (!tenantId.equals(TenantContext.require())) return null;
            var user = users.findById(ownerId)
                    .filter(account -> tenantId.equals(account.getTenantId()) && account.isEnabled())
                    .orElse(null);
            if (user == null || user.getRole() == null) return null;
            String project = threadId == null ? null
                    : threadService.getThread(threadId, tenantId, ownerId).getProjectId();
            var metadata = new RequestMetadata(ownerId, project,
                    java.util.UUID.randomUUID().toString(), user.getRole());
            ChatCompletionRequest request = new ChatCompletionRequest(
                    modelId, messages, true,
                    new SamplingParameters(DEFAULT_TEMPERATURE, null, null, null, null, null),
                    maxOutputTokens, null, null, null, null, metadata,
                    threadId == null ? Map.of(PipelineRequestKeys.BACKGROUND_TASK, "true")
                            : Map.of(PipelineRequestKeys.BACKGROUND_TASK, "true", "chat_id", threadId));
            return completionService.complete(request)
                    .ofType(StreamEvent.ContentDelta.class)
                    .map(StreamEvent.ContentDelta::text)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining())
                    .block(Duration.ofSeconds(timeoutSeconds));
        } catch (Exception e) {
            log.warn("LLM {} call failed: {}", taskLabel,
                    e.getClass().getSimpleName());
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
