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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.agent.AgentTaskService;
import ai.evacortex.nyravio.artifact.ArtifactDetectionOperator;
import ai.evacortex.nyravio.artifact.ArtifactService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageAttachmentRepository;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.MessageService;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ChatCompletionHandlerTest {

    private static final String CHAT_ID = "thread-abc";
    private static final String TENANT_ID = "tenant-1";
    private static final String OWNER_ID = "user-1";
    private static final String MODEL_ID = "gpt-4o";

    @Mock private MessageService messageService;
    @Mock private MessageRepository messageRepository;
    @Mock private MessageAttachmentRepository attachmentRepository;
    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private BackgroundTaskService backgroundTaskService;
    @Mock private ThreadService threadService;
    @Mock private ArtifactService artifactService;
    @Mock private EventPublisher eventPublisher;

    private final ai.evacortex.nyravio.preferences.UserPreferencesService preferences =
            org.mockito.Mockito.mock(ai.evacortex.nyravio.preferences.UserPreferencesService.class);
    private ChatCompletionHandler handler;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        handler = new ChatCompletionHandler(
                Runnable::run, Runnable::run,
                messageService, messageRepository,
                attachmentRepository, fileUploadRepository,
                backgroundTaskService, threadService,
                artifactService, new ArtifactDetectionOperator(),
                eventPublisher,
                preferences,
                new ToolExecutionProperties(64, 10, 30, 120));
    }

    @AfterEach
    void tearDown() {
        try { TenantContext.clear(); } catch (Exception ignored) {}
    }

    @Test
    void noChatIdReturnsUnwrappedStream() {
        ChatCompletionRequest request = requestWithoutChatId();
        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("hello"));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result)
                .expectNext(new StreamEvent.ContentDelta("hello"))
                .verifyComplete();

        verify(messageService, never()).createMessage(
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void secondSubscriptionCannotReplayStatefulCompletionOrItsTools() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();

        Flux<StreamEvent> wrapped = handler.wrapWithPersistence(
                Flux.just(new StreamEvent.ContentDelta("Answer"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)),
                request, TENANT_ID, OWNER_ID);

        StepVerifier.create(wrapped)
                .expectNextCount(2)
                .verifyComplete();
        StepVerifier.create(wrapped)
                .expectErrorMatches(error -> error instanceof IllegalStateException
                        && error.getMessage().contains("subscribed twice"))
                .verify();

        org.mockito.Mockito.verify(messageService,
                org.mockito.Mockito.times(2)).createMessage(
                any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any());
    }

    @Test
    void userMessagePersistedBeforeStream() {
        stubAssistantMessageCreation();
        ChatCompletionRequest request = requestWithChatId("Tell me about Java");
        stubUserMessageCreation();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Java is..."),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result)
                .expectNextCount(2)
                .verifyComplete();

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(messageService, timeout(2000).atLeast(1)).createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                roleCaptor.capture(), contentCaptor.capture(),
                isNull(), isNull(), isNull(), isNull(),
                any(), any(), any(), any());

        assertThat(roleCaptor.getAllValues()).contains(MessageRole.USER);
        List<String> contents = contentCaptor.getAllValues();
        int userIdx = roleCaptor.getAllValues().indexOf(MessageRole.USER);
        assertThat(contents.get(userIdx)).isEqualTo("Tell me about Java");
    }

    @Test
    void verifiedLegacyRegenerationDoesNotDuplicateStoredUserMessage() {
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Already persisted", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.verified_legacy_prefix", "true"));
        stubAssistantMessageCreation();
        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Replacement"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(messageService, never()).createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID), eq(MessageRole.USER),
                any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(messageService).createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID), eq(MessageRole.ASSISTANT),
                any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void managedSuccessfulAnswerCommitsRequestStatusWithPersistence() {
        String operationId = java.util.UUID.randomUUID().toString();
        ManagedConversationHistoryService history =
                org.mockito.Mockito.mock(ManagedConversationHistoryService.class);
        handler.configureManagedHistory(history);
        stubAssistantMessageCreation();
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Stored question", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.prepared_user_persisted", "true",
                        "nyravio.request_id", operationId));

        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                new StreamEvent.ContentDelta("Answer"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null)),
                request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(history).completeTurnOrThrow(operationId, TENANT_ID, OWNER_ID);
        verify(messageService, never()).createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID), eq(MessageRole.USER),
                any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = FinishReason.class, names = {"ERROR", "LIMIT_REACHED", "LENGTH"})
    void erroredProviderFinishDoesNotPersistPartialManagedAssistant(FinishReason reason) {
        String operationId = java.util.UUID.randomUUID().toString();
        ManagedConversationHistoryService history =
                org.mockito.Mockito.mock(ManagedConversationHistoryService.class);
        handler.configureManagedHistory(history);
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Stored question", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.prepared_user_persisted", "true",
                        "nyravio.request_id", operationId));

        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                new StreamEvent.ContentDelta("Partial"),
                new StreamEvent.FinishEvent(reason, "provider failure")),
                request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        org.mockito.Mockito.verifyNoInteractions(messageService);
        org.mockito.Mockito.verify(history, never()).completeTurnOrThrow(
                any(), any(), any());
    }

    @Test
    void managedSilentProviderEofDoesNotCommitPartialResponse() {
        String operationId = java.util.UUID.randomUUID().toString();
        ManagedConversationHistoryService history =
                org.mockito.Mockito.mock(ManagedConversationHistoryService.class);
        handler.configureManagedHistory(history);
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Stored question", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.prepared_user_persisted", "true",
                        "nyravio.request_id", operationId));

        StepVerifier.create(handler.wrapWithPersistence(
                Flux.just(new StreamEvent.ContentDelta("Unfinished")),
                request, TENANT_ID, OWNER_ID))
                .expectNextCount(1)
                .verifyComplete();

        org.mockito.Mockito.verifyNoInteractions(messageService);
        verify(history, never()).completeTurnOrThrow(any(), any(), any());
    }

    @Test
    void assistantMessagePersistedOnComplete() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreationWithMetadata();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi"),
                new StreamEvent.ContentDelta(" there!"),
                new StreamEvent.UsageReport(10, 5, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result)
                .expectNextCount(4)
                .verifyComplete();

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        ArgumentCaptor<String> contentCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Integer> tokenCaptor =
                ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> finishCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(messageService, timeout(2000).atLeast(2)).createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                roleCaptor.capture(), contentCaptor.capture(),
                isNull(), isNull(), isNull(), isNull(),
                tokenCaptor.capture(), any(), finishCaptor.capture(),
                any());

        int assistantIdx = roleCaptor.getAllValues()
                .indexOf(MessageRole.ASSISTANT);
        assertThat(assistantIdx).isGreaterThanOrEqualTo(0);
        assertThat(contentCaptor.getAllValues().get(assistantIdx))
                .isEqualTo("Hi there!");
        assertThat(tokenCaptor.getAllValues().get(assistantIdx))
                .isEqualTo(5);
        assertThat(finishCaptor.getAllValues().get(assistantIdx))
                .isEqualTo("stop");
    }

    @Test
    void assistantMessageNotPersistedOnError() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();

        Flux<StreamEvent> source = Flux.<StreamEvent>just(
                new StreamEvent.ContentDelta("partial"))
                .concatWith(Flux.error(new RuntimeException("stream error")));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result)
                .expectNext(new StreamEvent.ContentDelta("partial"))
                .expectError(RuntimeException.class)
                .verify();

        verify(messageService, after(500).times(1)).createMessage(
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        verify(messageService).createMessage(
                any(), any(), any(), roleCaptor.capture(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(roleCaptor.getValue()).isEqualTo(MessageRole.USER);
    }

    @Test
    void assistantMessageNotPersistedOnCancel() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("one"),
                new StreamEvent.ContentDelta("two"),
                new StreamEvent.ContentDelta("three"));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result.take(1))
                .expectNextCount(1)
                .verifyComplete();

        verify(messageService, after(500).times(1)).createMessage(
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void autoTitleTriggeredOnFirstExchange() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID)).thenReturn(2L);
        ChatThread thread = threadWithTitle(null);
        when(threadService.getThread(CHAT_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, timeout(2000))
                .generateTitleSync(CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID);
    }

    @Test
    void explicitTitleOptOutSkipsBackgroundGeneration() {
        var saved = org.mockito.Mockito.mock(ai.evacortex.nyravio.preferences.UserPreferences.class);
        when(saved.getAutoTitleEnabled()).thenReturn(false);
        when(preferences.getPreferences(TENANT_ID, OWNER_ID)).thenReturn(java.util.Optional.of(saved));
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID)).thenReturn(2L);
        ChatThread thread = threadWithTitle(null);
        when(threadService.getThread(CHAT_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, never())
                .generateTitleSync(CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID);
    }

    @Test
    void autoTitleNotTriggeredWhenTitleExists() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID)).thenReturn(2L);
        ChatThread thread = threadWithTitle("Existing title");
        when(threadService.getThread(CHAT_ID, TENANT_ID, OWNER_ID))
                .thenReturn(thread);

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, after(500).never())
                .generateTitleSync(any(), any(), any(), any());
    }

    @Test
    void autoTitleNotTriggeredWithSingleMessage() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID)).thenReturn(1L);

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, after(500).never())
                .generateTitleSync(any(), any(), any(), any());
    }

    @Test
    void filteredStructuredTurnDoesNotPersistAnAnswerOrRaiseEmptyResponse() {
        var base = requestWithChatId("Hello");
        var request = new ChatCompletionRequest(base.modelIdentifier(), base.messages(), true, null, 512, List.of(),
                new ResponseFormatConstraint(ResponseFormatType.JSON_OBJECT, null), null, null,
                base.metadata(), base.auxiliaryFields());
        stubUserMessageCreation();
        var filtered = new StreamEvent.FinishEvent(FinishReason.CONTENT_FILTER, null);
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(filtered), request, TENANT_ID, OWNER_ID))
                .expectNext(filtered).verifyComplete();
        var roles = ArgumentCaptor.forClass(MessageRole.class);
        verify(messageService).createMessage(any(), any(), any(), roles.capture(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(roles.getValue()).isEqualTo(MessageRole.USER);
    }

    @Test
    void emptyContentNotPersistedForAssistant() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(1)
                .expectErrorMessage("No final assistant message persisted").verify();

        verify(messageService, after(500).times(1)).createMessage(
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        verify(messageService).createMessage(
                any(), any(), any(), roleCaptor.capture(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(roleCaptor.getValue()).isEqualTo(MessageRole.USER);
    }

    @Test
    void validatedRegisteredModelIdentityIsPersistedInsteadOfProviderName() {
        var request = requestWithChatId("Hi");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        var validated = new ChatCompletionRequest("provider-model", request.messages(), true,
                null, null, null, null, null, null, null,
                Map.of(PipelineRequestKeys.RESOLVED_MODEL_ID, "registered-id"));
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                        new StreamEvent.ValidatedAuxEvent(validated),
                        new StreamEvent.ContentDelta("Response"),
                        new StreamEvent.FinishEvent(FinishReason.STOP, null)), request, TENANT_ID, OWNER_ID))
                .expectNextCount(3).verifyComplete();
        verify(messageService).createMessage(eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq(MessageRole.ASSISTANT), eq("Response"), isNull(), isNull(), isNull(),
                isNull(), any(), eq("registered-id"), eq("stop"), isNull());
        verify(backgroundTaskService, timeout(2000))
                .generateFollowUpSuggestions(CHAT_ID, TENANT_ID, OWNER_ID, "registered-id");
    }

    @Test
    void modelIdPassedToAssistantMessage() {
        ChatCompletionRequest request = requestWithChatId("Hi");
        stubUserMessageCreation();
        stubAssistantMessageCreation();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Response"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);
        ArgumentCaptor<String> modelCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(messageService, timeout(2000).atLeast(2)).createMessage(
                any(), any(), any(), roleCaptor.capture(), any(),
                any(), any(), any(), any(), any(),
                modelCaptor.capture(), any(), any());

        int assistantIdx = roleCaptor.getAllValues()
                .indexOf(MessageRole.ASSISTANT);
        assertThat(modelCaptor.getAllValues().get(assistantIdx))
                .isEqualTo(MODEL_ID);
    }

    @Test
    void extractLastUserContentFindsLastUser() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER, "first", null, null),
                new MessageEntry(LlmRole.ASSISTANT, "reply", null, null),
                new MessageEntry(LlmRole.USER, "second", null, null));

        assertThat(ChatCompletionHandler.extractLastUserContent(messages))
                .isEqualTo("second");
    }

    @Test
    void extractLastUserContentReturnsNullWhenNoUser() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, "system msg", null, null),
                new MessageEntry(LlmRole.ASSISTANT, "reply", null, null));

        assertThat(ChatCompletionHandler.extractLastUserContent(messages))
                .isNull();
    }

    @Test
    void extractLastUserContentSkipsBlankContent() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER, "first", null, null),
                new MessageEntry(LlmRole.USER, "  ", null, null));

        assertThat(ChatCompletionHandler.extractLastUserContent(messages))
                .isEqualTo("first");
    }

    @Test
    void extractLastUserContentReturnsNullForNullList() {
        assertThat(ChatCompletionHandler.extractLastUserContent(null))
                .isNull();
    }

    @Test
    void blankChatIdTreatedAsNoChatId() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER, "hello", null, null));
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID, messages, true, null, null,
                null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, "  "));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("hi"));

        Flux<StreamEvent> result = handler.wrapWithPersistence(
                source, request, TENANT_ID, OWNER_ID);

        StepVerifier.create(result)
                .expectNext(new StreamEvent.ContentDelta("hi"))
                .verifyComplete();

        verify(messageService, never()).createMessage(
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void userMessagePersistenceFailureDisallowsLostHistory() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        when(messageService.createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq(MessageRole.USER), any(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull()))
                .thenThrow(new RuntimeException("DB error"));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("reply"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectErrorSatisfies(e -> assertThat(e.getMessage())
                        .contains("Failed to save user message"))
                .verify();
    }

    @Test
    void autoTitleExceptionIsCaughtAndLogged() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID))
                .thenThrow(new RuntimeException("DB error"));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, after(500).never())
                .generateTitleSync(any(), any(), any(), any());
    }

    @Test
    void noUserContentSkipsUserMessagePersistence() {
        stubAssistantMessageCreation();
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, "system prompt", null, null));
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID, messages, true, null, null,
                null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("response"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(messageService, after(500).never()).createMessage(
                any(), any(), any(), eq(MessageRole.USER), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void finalAssistantMessageIncludesTaskMetadata() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreationWithMetadata();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.TaskStarted("task-42", "running",
                        "inline"),
                new StreamEvent.ContentDelta("Done"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(3)
                .verifyComplete();

        ArgumentCaptor<String> metadataCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);

        verify(messageService, timeout(2000).atLeast(2)).createMessage(
                any(), any(), any(), roleCaptor.capture(), any(),
                any(), any(), any(), any(), any(), any(), any(),
                metadataCaptor.capture());

        int assistantIdx = roleCaptor.getAllValues()
                .indexOf(MessageRole.ASSISTANT);
        assertThat(assistantIdx).isGreaterThanOrEqualTo(0);
        String metadata = metadataCaptor.getAllValues().get(assistantIdx);
        assertThat(metadata).contains("\"taskId\":\"task-42\"");
        assertThat(metadata).contains("\"agentMode\":true");
    }

    @Test
    void noMetadataWithoutAgentTaskId() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Reply"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        ArgumentCaptor<String> metadataCaptor =
                ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MessageRole> roleCaptor =
                ArgumentCaptor.forClass(MessageRole.class);

        verify(messageService, timeout(2000).atLeast(2)).createMessage(
                any(), any(), any(), roleCaptor.capture(), any(),
                any(), any(), any(), any(), any(), any(), any(),
                metadataCaptor.capture());

        int assistantIdx = roleCaptor.getAllValues()
                .indexOf(MessageRole.ASSISTANT);
        assertThat(metadataCaptor.getAllValues().get(assistantIdx))
                .isNull();
    }

    @Test
    void followUpSuggestionsTriggeredOnComplete() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID))
                .thenReturn(0L);
        when(backgroundTaskService.generateFollowUpSuggestions(
                CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID))
                .thenReturn(List.of("What else?", "Tell me more?"));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, timeout(2000))
                .generateFollowUpSuggestions(
                        CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID);
        verify(eventPublisher, timeout(2000))
                .publish(eq(TENANT_ID),
                        eq("thread.suggestions_generated"),
                        any(Map.class),
                        any());
    }

    @Test
    void followUpSuggestionsEmptyDoesNotPublish() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID))
                .thenReturn(0L);
        when(backgroundTaskService.generateFollowUpSuggestions(
                CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID))
                .thenReturn(List.of());

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, timeout(2000))
                .generateFollowUpSuggestions(
                        CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID);
        verify(eventPublisher, after(500).never())
                .publish(any(), eq("thread.suggestions_generated"),
                        any(), any());
    }

    @Test
    void followUpSuggestionsExceptionDoesNotBreakStream() {
        ChatCompletionRequest request = requestWithChatId("Hello");
        stubUserMessageCreation();
        stubAssistantMessageCreation();
        when(messageRepository.countByThreadIdAndTenantId(CHAT_ID, TENANT_ID))
                .thenReturn(0L);
        when(backgroundTaskService.generateFollowUpSuggestions(
                CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID))
                .thenThrow(new RuntimeException("Follow-up error"));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.ContentDelta("Hi!"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .verifyComplete();

        verify(backgroundTaskService, timeout(2000))
                .generateFollowUpSuggestions(
                        CHAT_ID, TENANT_ID, OWNER_ID, MODEL_ID);
    }

    @Test
    void agentTaskFailedWhenNoFinalAssistantMessagePersisted() {
        AgentTaskService agentTaskService =
                org.mockito.Mockito.mock(AgentTaskService.class);
        handler.configureAgentTaskService(agentTaskService);

        // Agent mode: TaskStarted but no content — persistAssistantMessage
        // returns null, so task must NOT reach COMPLETED.
        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Do something", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.prepared_user_persisted", "true"));

        // Stream emits TaskStarted (sets agentTaskId) but no ContentDelta
        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.TaskStarted("task-99", "running", "inline"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(2)
                .expectErrorMessage("No final assistant message persisted").verify();

        // completeTaskById must NOT have been called
        verify(agentTaskService, never()).completeTaskById(any());
        // failTaskById must have been called because no content was persisted
        verify(agentTaskService, org.mockito.Mockito.timeout(2000))
                .failTaskById(eq("task-99"),
                        eq("Final persistence failed: No final assistant message persisted"));
    }

    @Test
    void agentTaskCompletedWhenFinalAssistantMessagePersisted() {
        AgentTaskService agentTaskService =
                org.mockito.Mockito.mock(AgentTaskService.class);
        when(agentTaskService.completeTaskById("task-100")).thenReturn(true);
        handler.configureAgentTaskService(agentTaskService);
        stubAssistantMessageCreationWithMetadata();

        ChatCompletionRequest request = new ChatCompletionRequest(
                MODEL_ID,
                List.of(new MessageEntry(LlmRole.USER, "Do something", null, null)),
                true, null, null, null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID,
                        "nyravio.prepared_user_persisted", "true"));

        Flux<StreamEvent> source = Flux.just(
                new StreamEvent.TaskStarted("task-100", "running", "inline"),
                new StreamEvent.ContentDelta("Here are the results"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(handler.wrapWithPersistence(
                        source, request, TENANT_ID, OWNER_ID))
                .expectNextCount(3)
                .verifyComplete();

        // completeTaskById must have been called because content was persisted
        verify(agentTaskService, org.mockito.Mockito.timeout(2000))
                .completeTaskById(eq("task-100"));
        verify(agentTaskService, never()).failTaskById(any(), any());
    }

    private ChatCompletionRequest requestWithChatId(String userContent) {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER, userContent, null, null));
        return new ChatCompletionRequest(
                MODEL_ID, messages, true, null, null,
                null, null, null, null, null,
                Map.of(ChatCompletionHandler.CHAT_ID_KEY, CHAT_ID));
    }

    private ChatCompletionRequest requestWithoutChatId() {
        List<MessageEntry> messages = List.of(
                new MessageEntry(LlmRole.USER, "hello", null, null));
        return new ChatCompletionRequest(
                MODEL_ID, messages, true, null, null,
                null, null, null, null, null, null);
    }

    private void stubUserMessageCreation() {
        when(messageService.createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq(MessageRole.USER), any(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull()))
                .thenReturn(new ChatMessage(CHAT_ID, TENANT_ID,
                        MessageRole.USER, "content", "text/plain"));
    }

    private void stubAssistantMessageCreation() {
        when(messageService.createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq(MessageRole.ASSISTANT), any(), isNull(),
                isNull(), isNull(), isNull(), any(),
                any(), any(), isNull()))
                .thenReturn(new ChatMessage(CHAT_ID, TENANT_ID,
                        MessageRole.ASSISTANT, "content", "text/plain"));
    }

    private void stubAssistantMessageCreationWithMetadata() {
        when(messageService.createMessage(
                eq(CHAT_ID), eq(TENANT_ID), eq(OWNER_ID),
                eq(MessageRole.ASSISTANT), any(), isNull(),
                isNull(), isNull(), isNull(), any(),
                any(), any(), any()))
                .thenReturn(new ChatMessage(CHAT_ID, TENANT_ID,
                        MessageRole.ASSISTANT, "content", "text/plain"));
    }

    private ChatThread threadWithTitle(String title) {
        return new ChatThread(TENANT_ID, OWNER_ID, title,
                null, null, null);
    }
}
