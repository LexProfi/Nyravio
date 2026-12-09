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

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
import ai.evacortex.nyravio.error.NyravioException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class CompletionControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SseEventSerializer serializer = new SseEventSerializer(objectMapper);
    private final SseProperties sseProperties = new SseProperties(15, 10);

    @Test
    void errorStreamOnNullClaims() {
        CompletionController controller = controllerWith(noopService());

        Flux<ServerSentEvent<String>> result = controller.complete(
                minimalRequest(), requestWithoutClaims());

        List<ServerSentEvent<String>> events = result.collectList().block();

        assertThat(events).hasSize(2);
        assertContainsError(events.get(0), "Unauthorized");
        assertThat(events.get(1).data()).isEqualTo("[DONE]");
    }

    @Test
    void errorStreamOnMissingModel() {
        CompletionController controller = controllerWith(noopService());

        SseCompletionRequest request = new SseCompletionRequest(
                null,
                List.of(new SseCompletionRequest.SseMessage(
                        "user", "hi", null, null, null)),
                true, null, null, null, null, null, null, null, null, null, null, null);

        Flux<ServerSentEvent<String>> result = controller.complete(
                request, requestWithClaims());

        List<ServerSentEvent<String>> events = result.collectList().block();

        assertThat(events).hasSize(2);
        assertContainsError(events.get(0), "Model identifier is required");
    }

    @Test
    void errorStreamOnEmptyMessages() {
        CompletionController controller = controllerWith(noopService());

        SseCompletionRequest request = new SseCompletionRequest(
                "gpt-4o", List.of(),
                true, null, null, null, null, null, null, null, null, null, null, null);

        Flux<ServerSentEvent<String>> result = controller.complete(
                request, requestWithClaims());

        List<ServerSentEvent<String>> events = result.collectList().block();

        assertThat(events).hasSize(2);
        assertContainsError(events.get(0), "Messages list is required");
    }

    @Test
    void errorStreamWhenServiceThrowsNoProvider() {
        CompletionService service = throwingService(
                new NoProviderConfiguredException("gpt-4o"));
        CompletionController controller = controllerWith(service);

        Flux<ServerSentEvent<String>> result = controller.complete(
                minimalRequest(), requestWithClaims());

        List<ServerSentEvent<String>> events = result.collectList().block();

        assertThat(events).hasSize(2);
        assertContainsError(events.get(0), "No configured model provider");
    }

    @Test
    void unexpectedBackendFailureDoesNotLeakInternalDetailsToClient() {
        CompletionService service = mock(CompletionService.class);
        when(service.complete(any())).thenThrow(
                new IllegalStateException("jdbc://internal-db password=secret"));
        CompletionController controller = controllerWith(service);

        List<ServerSentEvent<String>> events = controller
                .complete(minimalRequest(), requestWithClaims())
                .collectList().block();

        assertThat(events).hasSize(2);
        assertContainsError(events.get(0), "Completion failed");
        assertThat(events.get(0).data()).doesNotContain("password=secret");
        assertThat(events.get(0).data()).doesNotContain("jdbc://internal-db");
        assertThat(events.get(1).data()).isEqualTo("[DONE]");
    }

    @Test
    void happyPathStreamsContentAndFinish() {
        CompletionService service = stubService(Flux.just(
                new StreamEvent.ContentDelta("Hello"),
                new StreamEvent.ContentDelta(" world"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null)));
        CompletionController controller = controllerWith(service);

        Flux<ServerSentEvent<String>> result = controller.complete(
                minimalRequest(), requestWithClaims());

        StepVerifier.create(result.filter(sse -> sse.data() != null))
                .assertNext(sse -> assertContentDelta(sse, "Hello"))
                .assertNext(sse -> assertContentDelta(sse, " world"))
                .assertNext(sse -> assertFinishReason(sse, "stop"))
                .assertNext(sse -> assertThat(sse.data()).isEqualTo("[DONE]"))
                .verifyComplete();
    }

    @Test
    void streamErrorMidFlightProducesErrorEventAndDone() {
        CompletionService service = stubService(
                Flux.<StreamEvent>just(new StreamEvent.ContentDelta("Partial"))
                        .concatWith(Flux.error(new RuntimeException("connection lost"))));
        CompletionController controller = controllerWith(service);

        Flux<ServerSentEvent<String>> result = controller.complete(
                minimalRequest(), requestWithClaims());

        List<ServerSentEvent<String>> events = result
                .filter(sse -> sse.data() != null)
                .collectList()
                .block(Duration.ofSeconds(5));

        assertThat(events).hasSizeGreaterThanOrEqualTo(3);
        assertContentDelta(events.get(0), "Partial");
        assertContainsError(events.get(events.size() - 2), "Stream interrupted");
        assertThat(events.get(events.size() - 1).data()).isEqualTo("[DONE]");
    }

    @Test
    void cancelTurnRequiresAuthenticatedOwnerAndDoesNotGuessRequestOwnership() {
        ManagedConversationHistoryService history = mock(ManagedConversationHistoryService.class);
        CompletionController controller = new CompletionController(noopService(),
                serializer, sseProperties, mock(ChatCompletionHandler.class),
                mock(ai.evacortex.nyravio.chat.ThreadService.class),
                mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class),
                history, mock(ai.evacortex.nyravio.corpus.AttachmentContextResolver.class));

        String requestId = UUID.randomUUID().toString();
        assertThat(controller.cancelTurn(requestId, requestWithoutClaims())
                .getStatusCode().value()).isEqualTo(401);
        org.mockito.Mockito.verifyNoInteractions(history);

        when(history.cancelTurn(requestId, "test-tenant", "user-1"))
                .thenReturn(true);
        assertThat(controller.cancelTurn(requestId, requestWithClaims())
                .getStatusCode().value()).isEqualTo(204);
        org.mockito.Mockito.verify(history).cancelTurn(
                requestId, "test-tenant", "user-1");
    }

    @Test
    void cancelTurnReturnsConflictWhenRequestCannotBeSafelyCancelled() {
        ManagedConversationHistoryService history = mock(ManagedConversationHistoryService.class);
        CompletionController controller = new CompletionController(noopService(),
                serializer, sseProperties, mock(ChatCompletionHandler.class),
                mock(ai.evacortex.nyravio.chat.ThreadService.class),
                mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class),
                history, mock(ai.evacortex.nyravio.corpus.AttachmentContextResolver.class));

        String requestId = UUID.randomUUID().toString();
        assertThat(controller.cancelTurn(requestId, requestWithClaims())
                .getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void keepAliveDoesNotExtendAbsoluteSseStreamDeadline() {
        CompletionController controller = controllerWith(
                stubService(Flux.never()), new SseProperties(1, 1));
        // Stream pings every second but must still end at the absolute
        // one-minute deadline. Filter comments to avoid 60 no-op assertions.
        StepVerifier.withVirtualTime(() ->
                controller.complete(minimalRequest(), requestWithClaims())
                        .filter(sse -> sse.data() != null))
                .thenAwait(Duration.ofSeconds(65))
                .assertNext(sse -> assertContainsError(sse,
                        "maximum stream duration"))
                .assertNext(sse -> assertThat(sse.data()).isEqualTo("[DONE]"))
                .verifyComplete();
    }

    private CompletionController controllerWith(CompletionService service) {
        return controllerWith(service, sseProperties);
    }

    private CompletionController controllerWith(CompletionService service,
                                                SseProperties properties) {
        ChatCompletionHandler handler = mock(ChatCompletionHandler.class);
        when(handler.wrapWithPersistence(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        return new CompletionController(service, serializer,
                properties, handler,
                mock(ai.evacortex.nyravio.chat.ThreadService.class),
                mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class),
                mock(ManagedConversationHistoryService.class),
                mock(ai.evacortex.nyravio.corpus.AttachmentContextResolver.class));
    }

    private CompletionService noopService() {
        return stubService(Flux.empty());
    }

    private CompletionService stubService(Flux<StreamEvent> events) {
        return new CompletionService(null, null, null, null,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null) {
            @Override
            public Flux<StreamEvent> complete(ChatCompletionRequest request) {
                return events;
            }
        };
    }

    private CompletionService throwingService(NyravioException ex) {
        return new CompletionService(null, null, null, null,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null) {
            @Override
            public Flux<StreamEvent> complete(ChatCompletionRequest request) {
                throw ex;
            }
        };
    }

    private static ToolLoopOrchestrator defaultOrchestrator() {
        ExternalToolRegistry extReg = mock(ExternalToolRegistry.class);
        when(extReg.resolveClient(any(), any()))
                .thenReturn(java.util.Optional.empty());
        var ledger = mock(ToolExecutionLedger.class);
        when(ledger.reserve(any(), any())).thenReturn(
                new ToolExecutionLedger.Reservation(
                        "test-reservation", true,
                        ToolExecutionLedger.State.RESERVED));
        when(ledger.markStarted(any(), any(), any())).thenReturn(true);
        when(ledger.markSucceeded(any(), any(), any())).thenReturn(true);
        return new ToolLoopOrchestrator(
                new DefaultToolDispatcher(
                        new BuiltInToolRegistry(List.of()),
                        extReg,
                        mock(ai.evacortex.nyravio.toolserver.PersonalToolRegistry.class),
                        mock(ai.evacortex.nyravio.toolserver.ToolTrustService.class),
                        mock(ai.evacortex.nyravio.toolserver.ToolApprovalService.class),
                        mock(ai.evacortex.nyravio.toolserver.PersonalToolServerConfigService.class),
                        mock(AuditService.class),
                        new ObjectMapper(),
                        null, ledger),
                new ToolExecutionProperties(64, 10, 30, 120));
    }

    private SseCompletionRequest minimalRequest() {
        return new SseCompletionRequest(
                "gpt-4o",
                List.of(new SseCompletionRequest.SseMessage(
                        "user", "Hello", null, null, null)),
                true, null, null, null, null, null, null, null, null, null, null, null);
    }

    private jakarta.servlet.http.HttpServletRequest requestWithClaims() {
        return new StubHttpServletRequest(
                new ai.evacortex.nyravio.identity.TokenClaims(
                        "user-1", "test-tenant",
                        ai.evacortex.nyravio.identity.Role.USER,
                        ai.evacortex.nyravio.identity.TokenType.ACCESS,
                        UUID.randomUUID().toString(),
                        java.time.Instant.now().plusSeconds(3600)),
                UUID.randomUUID().toString());
    }

    private jakarta.servlet.http.HttpServletRequest requestWithoutClaims() {
        return new StubHttpServletRequest(null, null);
    }

    private void assertContentDelta(ServerSentEvent<String> sse, String expected) {
        try {
            JsonNode node = objectMapper.readTree(sse.data());
            assertThat(node.get("choices").get(0).get("delta")
                    .get("content").asString()).isEqualTo(expected);
        } catch (Exception e) {
            throw new AssertionError("Failed to parse SSE data", e);
        }
    }

    private void assertFinishReason(ServerSentEvent<String> sse, String expected) {
        try {
            JsonNode node = objectMapper.readTree(sse.data());
            assertThat(node.get("choices").get(0).get("finish_reason").asString())
                    .isEqualTo(expected);
        } catch (Exception e) {
            throw new AssertionError("Failed to parse SSE data", e);
        }
    }

    private void assertContainsError(ServerSentEvent<String> sse, String substring) {
        try {
            JsonNode node = objectMapper.readTree(sse.data());
            assertThat(node.get("error").get("message").asString())
                    .contains(substring);
        } catch (Exception e) {
            throw new AssertionError("Failed to parse SSE data", e);
        }
    }
}
