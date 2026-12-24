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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.LocalTitle;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.CompletionService;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.StreamEvent;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class BackgroundTaskServiceTest {

    private static final String THREAD_ID = "thread-1";
    private static final String TENANT_ID = "tenant-1";
    private static final String OWNER_ID = "owner-1";
    private static final String CHAT_MODEL_ID = "gpt-4o";

    @Mock
    private CompletionService completionService;
    @Mock
    private AdminConfigService adminConfigService;
    @Mock
    private ThreadService threadService;
    @Mock
    private MessageRepository messageRepository;


    private final ObjectMapper objectMapper = new ObjectMapper();
    @Mock private UserRepository users;
    private BackgroundTaskService service;

    @org.junit.jupiter.api.AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        org.mockito.Mockito.lenient().when(users.findById(OWNER_ID)).thenReturn(Optional.of(
                new User(TENANT_ID, "owner@example.test", "Owner", "hash", Role.USER)));
        org.mockito.Mockito.lenient().when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(new ChatThread(TENANT_ID, OWNER_ID, null, null, CHAT_MODEL_ID, null));
        org.mockito.Mockito.lenient().when(threadService.claimTitleGeneration(
                THREAD_ID, TENANT_ID, OWNER_ID)).thenReturn(true);
        org.mockito.Mockito.lenient().when(threadService.applyGeneratedTitle(
                eq(THREAD_ID), eq(TENANT_ID), eq(OWNER_ID), any())).thenReturn(true);
        service = new BackgroundTaskService(
                Runnable::run,
                completionService, adminConfigService,
                threadService, messageRepository,
                objectMapper, users);
    }

    @Test
    void syncTitleWithValidJsonResponse() {
        setupDefaultConfig();
        setupMessages(
                userMessage("How do I deploy to Kubernetes?"),
                assistantMessage("You can use kubectl apply..."));
        setupLlmResponse("{\"title\": \"Kubernetes deployment guide\"}");

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("Kubernetes deployment guide");
        var sent = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(sent.capture());
        assertThat(sent.getValue().isBackgroundTask()).isTrue();
        assertThat(sent.getValue().metadata()).isNotNull();
        assertThat(sent.getValue().metadata().userId()).isEqualTo(OWNER_ID);
        verify(threadService).applyGeneratedTitle(THREAD_ID, TENANT_ID, OWNER_ID,
                "Kubernetes deployment guide");
    }

    @Test
    void syncTitleWithPlainTextResponse() {
        setupDefaultConfig();
        setupMessages(userMessage("Tell me about quantum computing"));
        setupLlmResponse("Quantum computing overview");

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("Quantum computing overview");
    }

    @Test
    void syncTitleLlmFailureFallsBackToUserContent() {
        setupDefaultConfig();
        setupMessages(userMessage("Help with Python decorators"));
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("Help with Python decorators");
        verify(threadService, never()).applyGeneratedTitle(any(), any(), any(), any());
    }

    @Test
    void syncTitleEmptyLlmResponseFallsBack() {
        setupDefaultConfig();
        setupMessages(userMessage("Explain async/await"));
        when(completionService.complete(any())).thenReturn(Flux.empty());

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isNotNull();
        assertThat(title).startsWith("Explain");
    }

    @Test
    void syncTitleDisabledReturnsNull() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTO_TITLING_ENABLED, false);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isNull();
        verify(messageRepository, never())
                .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(any(), any());
    }

    @Test
    void syncTitleNoMessagesReturnsNull() {
        setupDefaultConfig();
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(Page.empty());

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void syncTitleOnlyUserMessageStillWorks() {
        setupDefaultConfig();
        setupMessages(userMessage("What is machine learning?"));
        setupLlmResponse("{\"title\": \"Machine learning basics\"}");

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("Machine learning basics");
    }

    @Test
    void syncTitleNoModelReturnsNull() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
        setupMessages(userMessage("Hello"));

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, null);

        assertThat(title).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void requestParametersCorrect() {
        setupDefaultConfig();
        setupMessages(userMessage("Test content"));
        setupLlmResponse("Test title");

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());

        ChatCompletionRequest req = captor.getValue();
        assertThat(req.modelIdentifier()).isEqualTo(CHAT_MODEL_ID);
        assertThat(req.streaming()).isTrue();
        assertThat(req.samplingParameters().temperature())
                .isEqualTo(BackgroundTaskService.DEFAULT_TEMPERATURE);
        assertThat(req.maxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_MAX_TOKENS);
        assertThat(req.tools()).isNull();
        assertThat(req.responseFormat()).isNull();
        assertThat(req.thinkingBudget()).isNull();
        assertThat(req.messages()).hasSize(2);
        assertThat(req.messages().get(0).role()).isEqualTo(LlmRole.SYSTEM);
        assertThat(req.messages().get(0).content())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_TITLE_PROMPT);
        assertThat(req.messages().get(1).role()).isEqualTo(LlmRole.USER);
        assertThat(req.messages().get(1).content())
                .isEqualTo("Test content");
    }

    @Test
    void promptFromAdminConfigOverride() {
        String customPrompt = "Generate a title in exactly 2 words";
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_TITLE_GENERATION_PROMPT,
                customPrompt);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        setupMessages(userMessage("Some question"));
        setupLlmResponse("Custom title");

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());
        assertThat(captor.getValue().messages().get(0).content())
                .isEqualTo(customPrompt);
    }

    @Test
    void asyncRejectsNullTenantId() {
        assertThatThrownBy(() -> service.generateTitleAsync(
                THREAD_ID, null, OWNER_ID, CHAT_MODEL_ID))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void asyncRejectsBlankTenantId() {
        assertThatThrownBy(() -> service.generateTitleAsync(
                THREAD_ID, "  ", OWNER_ID, CHAT_MODEL_ID))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void asyncSkipsWhenTitleAlreadySet() {
        ChatThread thread = new ChatThread(
                TENANT_ID, OWNER_ID, "Existing title",
                null, CHAT_MODEL_ID, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);

        service.generateTitleAsync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(threadService, timeout(2000))
                .getThread(THREAD_ID, TENANT_ID, OWNER_ID);
        verify(completionService, after(500).never()).complete(any());
    }

    @Test
    void asyncHappyPathGeneratesTitle() {
        ChatThread thread = new ChatThread(
                TENANT_ID, OWNER_ID, null,
                null, CHAT_MODEL_ID, null);
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);
        setupDefaultConfig();
        setupMessages(userMessage("How does DNS work?"));
        setupLlmResponse("{\"title\": \"DNS resolution explained\"}");

        service.generateTitleAsync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(threadService, timeout(2000)).applyGeneratedTitle(
                THREAD_ID, TENANT_ID, OWNER_ID, "DNS resolution explained");
    }

    @Test
    void resolveModelLocalPreferred() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, "local-model", "external-model",
                "prompt", 5, 100,
                true, "follow-up prompt", 200,
                false, -1, "emoji", "autocomplete", "image",
                null, 500, 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("local-model");
    }

    @Test
    void resolveModelExternalWhenNoLocal() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, "external-model",
                "prompt", 5, 100,
                true, "follow-up prompt", 200,
                false, -1, "emoji", "autocomplete", "image",
                null, 500, 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("external-model");
    }

    @Test
    void resolveModelFallsToChatModel() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, null, "prompt", 5, 100,
                true, "follow-up prompt", 200,
                false, -1, "emoji", "autocomplete", "image",
                null, 500, 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("chat-model");
    }

    @Test
    void resolveModelNullWhenNoneConfigured() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, null, "prompt", 5, 100,
                true, "follow-up prompt", 200,
                false, -1, "emoji", "autocomplete", "image",
                null, 500, 200);

        assertThat(BackgroundTaskService.resolveModel(config, null)).isNull();
    }

    @Test
    void fallbackTitleTruncatesLongContent() {
        String longContent = "A".repeat(200);

        String fallback = LocalTitle.from(longContent);

        assertThat(fallback).hasSize(
                LocalTitle.LIMIT);
    }

    @Test
    void fallbackTitleReturnsNullForBlankOrNull() {
        assertThat(LocalTitle.from("  ")).isNull();
        assertThat(LocalTitle.from(null)).isNull();
    }

    @Test
    void fallbackUsesFirstUserMessageNotConcatenatedContent() {
        setupDefaultConfig();
        setupMessages(
                userMessage("How do I deploy?"),
                assistantMessage("You need to configure the CI pipeline..."));
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("How do I deploy?");
    }

    @Test
    void whitespaceOnlyLlmResponseFallsBack() {
        setupDefaultConfig();
        setupMessages(userMessage("Explain containers"));
        setupLlmResponse("   ");

        String title = service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(title).isEqualTo("Explain containers");
    }

    @Test
    void buildContentSkipsNullAndBlankMessages() {
        ChatMessage nullContent = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.USER, null, "text/plain");
        ChatMessage blankContent = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.ASSISTANT, "   ", "text/plain");

        String result = BackgroundTaskService
                .buildContentForTitleGeneration(List.of(
                        nullContent, blankContent));

        assertThat(result).isNull();
    }

    @Test
    void extractFirstUserContentSkipsNonUserRoles() {
        ChatMessage systemMsg = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.SYSTEM, "You are helpful", "text/plain");
        ChatMessage userMsg = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.USER, "My question", "text/plain");

        String result = BackgroundTaskService
                .extractFirstUserContent(List.of(systemMsg, userMsg));

        assertThat(result).isEqualTo("My question");
    }

    @Test
    void aConcurrentClaimDoesNotDispatchAnotherRequest() {
        setupDefaultConfig();
        setupMessages(userMessage("Deploy to Kubernetes"));
        when(threadService.claimTitleGeneration(THREAD_ID, TENANT_ID, OWNER_ID)).thenReturn(false);
        assertThat(service.generateTitleSync(THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID)).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void multilineCodeCannotReplaceTheLocalTitle() {
        setupDefaultConfig();
        setupMessages(userMessage("Deploy to Kubernetes"));
        setupLlmResponse("```java\nint x;\n```");
        assertThat(service.generateTitleSync(THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID)).isNull();
        verify(threadService, never()).applyGeneratedTitle(any(), any(), any(), any());
    }

    @Test
    void syncTitleDoesNotPublishEventWhenNull() {
        setupDefaultConfig();
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(Page.empty());

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(threadService, never()).applyGeneratedTitle(
                any(), any(), any(), any());
    }

    @Test
    void syncTitleDoesNotPublishWhenDisabled() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTO_TITLING_ENABLED, false);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(threadService, never()).applyGeneratedTitle(
                any(), any(), any(), any());
    }

    @Test
    void followUpReturnsQuestions() {
        setupDefaultConfig();
        setupMessagesDesc(
                userMessage("What is Docker?"),
                assistantMessage("Docker is a containerization platform."));
        setupLlmResponse(
                "{\"questions\": [\"How do I install Docker?\", "
                        + "\"What are Docker images?\"]}");

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).containsExactly(
                "How do I install Docker?",
                "What are Docker images?");
    }

    @Test
    void projectFollowUpUsesVerifiedScopeAndRejectsFailedStreams() {
        setupDefaultConfig();
        setupMessagesDesc(userMessage("How?"), assistantMessage("Try a small example."));
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(new ChatThread(TENANT_ID, OWNER_ID, null, "project", CHAT_MODEL_ID, null));
        var json = new StreamEvent.ContentDelta("{\"questions\":[\"Why?\"]}");
        when(completionService.complete(any())).thenReturn(Flux.just(json,
                new StreamEvent.FinishEvent(ai.evacortex.nyravio.llm.FinishReason.ERROR, null)));
        assertThat(service.generateFollowUpSuggestions(THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID)).isEmpty();
        var capture = ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(capture.capture());
        var request = capture.getValue();
        assertThat(request.isBackgroundTask()).isTrue();
        assertThat(request.metadata().projectId()).isEqualTo("project");
        assertThat(request.metadata().userId()).isEqualTo(OWNER_ID);
        assertThat(request.messages().getLast().content()).isEqualTo("User: How?\n\nAssistant: Try a small example.");
    }

    @Test
    void followUpTimeoutCancelsProviderWithoutPublishingPartialQuestions() {
        var config = objectMapper.createObjectNode().put(BackgroundTaskConfig.FIELD_SYNC_TIMEOUT_SECONDS, 1);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY)).thenReturn(Optional.of(config));
        setupMessagesDesc(userMessage("How?"));
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        when(completionService.complete(any())).thenReturn(Flux.<StreamEvent>never()
                .doOnCancel(() -> cancelled.set(true)));
        assertThat(service.generateFollowUpSuggestions(THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID)).isEmpty();
        assertThat(cancelled).isTrue();
    }

    @Test
    void followUpDisabledReturnsEmpty() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_FOLLOW_UP_ENABLED, false);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEmpty();
        verify(messageRepository, never())
                .findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(any(), any());
    }

    @Test
    void followUpMalformedJsonReturnsEmpty() {
        setupDefaultConfig();
        setupMessagesDesc(userMessage("Hello"));
        setupLlmResponse("not valid json");

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEmpty();
    }

    @Test
    void followUpNoMessagesReturnsEmpty() {
        setupDefaultConfig();
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(Page.empty());

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEmpty();
        verify(completionService, never()).complete(any());
    }

    @Test
    void followUpLlmErrorReturnsEmpty() {
        setupDefaultConfig();
        setupMessagesDesc(
                userMessage("What is Docker?"),
                assistantMessage("Docker is a containerization platform."));
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEmpty();
    }

    @Test
    void followUpNullModelReturnsEmpty() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
        setupMessagesDesc(userMessage("Hello"));

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, null);

        assertThat(result).isEmpty();
        verify(completionService, never()).complete(any());
    }

    @Test
    void followUpUsesFollowUpPromptNotTitlePrompt() {
        setupDefaultConfig();
        setupMessagesDesc(userMessage("Test content"));
        setupLlmResponse("{\"questions\": [\"Q?\"]}");

        service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());

        ChatCompletionRequest req = captor.getValue();
        assertThat(req.messages().get(0).content())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_FOLLOW_UP_PROMPT);
        assertThat(req.maxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_FOLLOW_UP_MAX_TOKENS);
    }

    @Test
    void buildContentForFollowUpIncludesRoleLabels() {
        List<ChatMessage> messages = List.of(
                userMessage("How does Docker work?"),
                assistantMessage("Docker uses containers."));

        String content = BackgroundTaskService
                .buildContentForFollowUp(messages);

        assertThat(content)
                .contains("User: How does Docker work?")
                .contains("Assistant: Docker uses containers.");
    }

    @Test
    void buildContentForFollowUpSkipsToolAndSystemMessages() {
        ChatMessage tool = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.TOOL, "Tool output", "text/plain");
        ChatMessage system = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.SYSTEM, "System prompt", "text/plain");

        String result = BackgroundTaskService
                .buildContentForFollowUp(List.of(
                        userMessage("Question"),
                        tool,
                        system,
                        assistantMessage("Answer")));

        assertThat(result)
                .isEqualTo("User: Question\n\nAssistant: Answer");
    }

    @Test
    void buildContentForFollowUpSkipsBlankMessages() {
        ChatMessage nullContent = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.USER, null, "text/plain");
        ChatMessage blankContent = new ChatMessage(
                THREAD_ID, TENANT_ID,
                MessageRole.ASSISTANT, "   ", "text/plain");

        String result = BackgroundTaskService
                .buildContentForFollowUp(List.of(
                        nullContent, blankContent));

        assertThat(result).isNull();
    }

    // --- Emoji reaction tests ---

    @Test
    void emojiReactionHappyPath() {
        setupDefaultConfig();
        setupLlmResponse("\uD83D\uDE80");

        String emoji = service.generateEmojiReaction(
                "I just deployed to production!",
                TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        assertThat(emoji).isEqualTo("\uD83D\uDE80");
    }

    @Test
    void messageReactionUsesTheOwnersThreadModel() {
        when(messageRepository.findById("message")).thenReturn(Optional.of(assistantMessage("Great job!")));
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID))
                .thenReturn(new ChatThread(TENANT_ID, OWNER_ID, "Title", null, CHAT_MODEL_ID, null));
        setupDefaultConfig();
        setupLlmResponse("🚀");
        assertThat(service.suggestEmojiForMessage("message", TENANT_ID, OWNER_ID)).contains("🚀");
    }

    @Test
    void missingAndForeignMessagesNeverReachThreadLookupOrGeneration() {
        when(messageRepository.findById("missing")).thenReturn(Optional.empty());
        when(messageRepository.findById("foreign")).thenReturn(Optional.of(
                new ChatMessage(THREAD_ID, "other", MessageRole.ASSISTANT, "secret", "text/plain")));
        assertThat(service.suggestEmojiForMessage("missing", TENANT_ID, OWNER_ID)).isEmpty();
        assertThat(service.suggestEmojiForMessage("foreign", TENANT_ID, OWNER_ID)).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(threadService, completionService);
    }

    @Test
    void inaccessibleThreadStopsReactionBeforeGeneration() {
        when(messageRepository.findById("message")).thenReturn(Optional.of(assistantMessage("secret")));
        when(threadService.getThread(THREAD_ID, TENANT_ID, OWNER_ID)).thenThrow(new ThreadNotFoundException());
        assertThatThrownBy(() -> service.suggestEmojiForMessage("message", TENANT_ID, OWNER_ID))
                .isInstanceOf(ThreadNotFoundException.class);
        org.mockito.Mockito.verifyNoInteractions(completionService);
    }

    @Test
    void emojiReactionNullInputReturnsFallback() {
        String emoji = service.generateEmojiReaction(
                null, TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        assertThat(emoji).isEqualTo(BackgroundTaskService.FALLBACK_EMOJI);
        verify(completionService, never()).complete(any());
    }

    @Test
    void emojiReactionBlankInputReturnsFallback() {
        String emoji = service.generateEmojiReaction(
                "  ", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        assertThat(emoji).isEqualTo(BackgroundTaskService.FALLBACK_EMOJI);
        verify(completionService, never()).complete(any());
    }

    @Test
    void emojiReactionNoModelReturnsFallback() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        String emoji = service.generateEmojiReaction(
                "Hello world", TENANT_ID, OWNER_ID, null, THREAD_ID);

        assertThat(emoji).isEqualTo(BackgroundTaskService.FALLBACK_EMOJI);
        verify(completionService, never()).complete(any());
    }

    @Test
    void emojiReactionLlmErrorReturnsFallback() {
        setupDefaultConfig();
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        String emoji = service.generateEmojiReaction(
                "Hello world", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        assertThat(emoji).isEqualTo(BackgroundTaskService.FALLBACK_EMOJI);
    }

    @Test
    void emojiReactionUsesCorrectPrompt() {
        setupDefaultConfig();
        setupLlmResponse("\uD83D\uDC4D");

        service.generateEmojiReaction(
                "Test message", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());

        ChatCompletionRequest req = captor.getValue();
        assertThat(req.messages().get(0).content())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_EMOJI_PROMPT);
        assertThat(req.maxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_MAX_OUTPUT_TOKENS);
    }

    @Test
    void emojiReactionCustomPromptFromConfig() {
        String customPrompt = "Pick a fun emoji";
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_EMOJI_GENERATION_PROMPT,
                customPrompt);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        setupLlmResponse("\uD83C\uDF89");

        service.generateEmojiReaction(
                "Party time!", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());
        assertThat(captor.getValue().messages().get(0).content())
                .isEqualTo(customPrompt);
    }

    @Test
    void emojiReactionInvalidOutputReturnsFallback() {
        setupDefaultConfig();
        setupLlmResponse("not an emoji at all");

        String emoji = service.generateEmojiReaction(
                "Test", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, THREAD_ID);

        assertThat(emoji).isEqualTo(BackgroundTaskService.FALLBACK_EMOJI);
    }

    // --- Autocomplete tests ---

    @Test
    void autocompleteHappyPath() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        setupLlmResponse(" and then we deploy it");

        String result = service.generateAutocomplete(
                "First we build the app", TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEqualTo("and then we deploy it");
    }

    @Test
    void autocompleteDisabledReturnsNull() {
        setupDefaultConfig();

        String result = service.generateAutocomplete(
                "Hello", TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void autocompleteNullInputReturnsNull() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        String result = service.generateAutocomplete(
                null, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void autocompleteNoModelReturnsNull() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        String result = service.generateAutocomplete(
                "Hello", TENANT_ID, OWNER_ID, null);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void autocompleteLlmErrorReturnsNull() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        String result = service.generateAutocomplete(
                "Hello world", TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isNull();
    }

    @Test
    void autocompleteMaxInputLengthTruncates() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH, 10);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        setupLlmResponse(" continuation");

        service.generateAutocomplete(
                "A very long input that exceeds the limit",
                TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());
        assertThat(captor.getValue().messages().get(1).content())
                .hasSize(10)
                .isEqualTo(" the limit");
    }

    @Test
    void autocompleteMaxInputLengthUnlimited() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_MAX_INPUT_LENGTH, -1);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        String longInput = "A".repeat(5000);
        setupLlmResponse(" continuation");

        service.generateAutocomplete(
                longInput, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());
        assertThat(captor.getValue().messages().get(1).content())
                .hasSize(5000);
    }

    @Test
    void autocompleteUsesCorrectPromptAndMaxTokens() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_AUTOCOMPLETE_ENABLED, true);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));
        setupLlmResponse(" continuation");

        service.generateAutocomplete(
                "Hello", TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());

        ChatCompletionRequest req = captor.getValue();
        assertThat(req.messages().get(0).content())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_PROMPT);
        assertThat(req.maxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_AUTOCOMPLETE_MAX_TOKENS);
    }

    // --- Image prompt tests ---

    @Test
    void imagePromptHappyPath() {
        setupDefaultConfig();
        setupLlmResponse("A vibrant sunset over misty mountains");

        String result = service.generateImagePrompt(
                "sunset over mountains", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, null);

        assertThat(result)
                .isEqualTo("A vibrant sunset over misty mountains");
    }

    @Test
    void imagePromptNullInputReturnsNull() {
        String result = service.generateImagePrompt(
                null, TENANT_ID, OWNER_ID, CHAT_MODEL_ID, null);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void imagePromptBlankInputReturnsNull() {
        String result = service.generateImagePrompt(
                "  ", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, null);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void imagePromptNoModelReturnsNull() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());

        String result = service.generateImagePrompt(
                "A cat", TENANT_ID, OWNER_ID, null, null);

        assertThat(result).isNull();
        verify(completionService, never()).complete(any());
    }

    @Test
    void imagePromptLlmErrorReturnsNull() {
        setupDefaultConfig();
        when(completionService.complete(any()))
                .thenReturn(Flux.error(
                        new RuntimeException("Provider unavailable")));

        String result = service.generateImagePrompt(
                "A cat", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, null);

        assertThat(result).isNull();
    }

    @Test
    void imagePromptUsesCorrectPromptAndMaxTokens() {
        setupDefaultConfig();
        setupLlmResponse("optimized prompt");

        service.generateImagePrompt(
                "A cat", TENANT_ID, OWNER_ID, CHAT_MODEL_ID, null);

        ArgumentCaptor<ChatCompletionRequest> captor =
                ArgumentCaptor.forClass(ChatCompletionRequest.class);
        verify(completionService).complete(captor.capture());

        ChatCompletionRequest req = captor.getValue();
        assertThat(req.messages().get(0).content())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_IMAGE_PROMPT_PROMPT);
        assertThat(req.maxOutputTokens())
                .isEqualTo(BackgroundTaskConfig.DEFAULT_MAX_OUTPUT_TOKENS);
    }

    // --- Voice mode tests ---

    @Test
    void voiceModePromptNullByDefault() {
        setupDefaultConfig();
        assertThat(service.getVoiceModeSystemPrompt(TENANT_ID)).isNull();
    }

    @Test
    void voiceModePromptReturnsConfiguredValue() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_VOICE_MODE_PROMPT_OVERRIDE,
                "You are a voice assistant");
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        String prompt = service.getVoiceModeSystemPrompt(TENANT_ID);

        assertThat(prompt).isEqualTo("You are a voice assistant");
    }

    private void setupDefaultConfig() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
    }

    private void setupMessages(ChatMessage... msgs) {
        Page<ChatMessage> page = new PageImpl<>(List.of(msgs));
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(page);
    }

    private void setupMessagesDesc(ChatMessage... msgs) {
        List<ChatMessage> reversed = new java.util.ArrayList<>(List.of(msgs));
        java.util.Collections.reverse(reversed);
        Page<ChatMessage> descPage = new PageImpl<>(reversed);
        when(messageRepository.findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(descPage);
    }

    private void setupLlmResponse(String text) {
        Flux<StreamEvent> events = Flux.<StreamEvent>just(
                new StreamEvent.ContentDelta(text));
        when(completionService.complete(any())).thenReturn(events);
    }

    private ChatMessage userMessage(String content) {
        return new ChatMessage(THREAD_ID, TENANT_ID,
                MessageRole.USER, content, "text/plain");
    }

    private ChatMessage assistantMessage(String content) {
        return new ChatMessage(THREAD_ID, TENANT_ID,
                MessageRole.ASSISTANT, content, "text/plain");
    }
}
