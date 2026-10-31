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
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.CompletionService;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.StreamEvent;
import java.util.List;
import java.util.Map;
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
    @Mock
    private EventPublisher eventPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private BackgroundTaskService service;

    @BeforeEach
    void setUp() {
        service = new BackgroundTaskService(
                completionService, adminConfigService,
                threadService, messageRepository,
                objectMapper, eventPublisher);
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
        verify(threadService).updateThread(
                THREAD_ID, TENANT_ID, OWNER_ID,
                "Kubernetes deployment guide", null, null, null, null);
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
        verify(threadService).updateThread(
                THREAD_ID, TENANT_ID, OWNER_ID,
                "Help with Python decorators", null, null, null, null);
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
                .findAllByThreadIdOrderByCreatedAtAsc(any(), any());
    }

    @Test
    void syncTitleNoMessagesReturnsNull() {
        setupDefaultConfig();
        when(messageRepository.findAllByThreadIdOrderByCreatedAtAsc(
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

        verify(threadService, timeout(2000)).updateThread(
                eq(THREAD_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq("DNS resolution explained"),
                eq(null), eq(null), eq(null), eq(null));
    }

    @Test
    void resolveModelLocalPreferred() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, "local-model", "external-model",
                "prompt", 5, 100,
                true, "follow-up prompt", 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("local-model");
    }

    @Test
    void resolveModelExternalWhenNoLocal() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, "external-model",
                "prompt", 5, 100,
                true, "follow-up prompt", 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("external-model");
    }

    @Test
    void resolveModelFallsToChatModel() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, null, "prompt", 5, 100,
                true, "follow-up prompt", 200);

        assertThat(BackgroundTaskService.resolveModel(config, "chat-model"))
                .isEqualTo("chat-model");
    }

    @Test
    void resolveModelNullWhenNoneConfigured() {
        BackgroundTaskConfig config = new BackgroundTaskConfig(
                true, null, null, "prompt", 5, 100,
                true, "follow-up prompt", 200);

        assertThat(BackgroundTaskService.resolveModel(config, null)).isNull();
    }

    @Test
    void fallbackTitleTruncatesLongContent() {
        String longContent = "A".repeat(200);

        String fallback = BackgroundTaskService.fallbackTitle(longContent);

        assertThat(fallback).hasSize(
                BackgroundTaskService.FALLBACK_TITLE_MAX_LENGTH);
    }

    @Test
    void fallbackTitleReturnsNullForBlankOrNull() {
        assertThat(BackgroundTaskService.fallbackTitle("  ")).isNull();
        assertThat(BackgroundTaskService.fallbackTitle(null)).isNull();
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

        assertThat(title).isEqualTo("How do I deploy");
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
    void syncTitlePublishesEventAfterUpdate() {
        setupDefaultConfig();
        setupMessages(userMessage("Deploy to Kubernetes"));
        setupLlmResponse("{\"title\": \"K8s deployment\"}");

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(eventPublisher).publish(
                eq(TENANT_ID), eq("thread.title_updated"),
                eq(Map.of("threadId", THREAD_ID,
                        "title", "K8s deployment")),
                eq(EventTarget.forUser(OWNER_ID)));
    }

    @Test
    void syncTitleDoesNotPublishEventWhenNull() {
        setupDefaultConfig();
        when(messageRepository.findAllByThreadIdOrderByCreatedAtAsc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(Page.empty());

        service.generateTitleSync(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        verify(eventPublisher, never()).publish(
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

        verify(eventPublisher, never()).publish(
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
    void followUpDisabledReturnsEmpty() {
        ObjectNode config = objectMapper.createObjectNode();
        config.put(BackgroundTaskConfig.FIELD_FOLLOW_UP_ENABLED, false);
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.of(config));

        List<String> result = service.generateFollowUpSuggestions(
                THREAD_ID, TENANT_ID, OWNER_ID, CHAT_MODEL_ID);

        assertThat(result).isEmpty();
        verify(messageRepository, never())
                .findAllByThreadIdOrderByCreatedAtDesc(any(), any());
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
        when(messageRepository.findAllByThreadIdOrderByCreatedAtDesc(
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

    private void setupDefaultConfig() {
        when(adminConfigService.read(BackgroundTaskConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
    }

    private void setupMessages(ChatMessage... msgs) {
        Page<ChatMessage> page = new PageImpl<>(List.of(msgs));
        when(messageRepository.findAllByThreadIdOrderByCreatedAtAsc(
                eq(THREAD_ID), any(Pageable.class)))
                .thenReturn(page);
    }

    private void setupMessagesDesc(ChatMessage... msgs) {
        List<ChatMessage> reversed = new java.util.ArrayList<>(List.of(msgs));
        java.util.Collections.reverse(reversed);
        Page<ChatMessage> descPage = new PageImpl<>(reversed);
        when(messageRepository.findAllByThreadIdOrderByCreatedAtDesc(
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
