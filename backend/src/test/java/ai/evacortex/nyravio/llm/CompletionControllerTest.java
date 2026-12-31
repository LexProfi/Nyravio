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
import ai.evacortex.nyravio.tool.DefaultToolDispatcher;

import ai.evacortex.nyravio.error.NyravioException;
import ai.evacortex.nyravio.tenant.TenantContext;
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(TerminalSignal.class)
    void managedStreamTerminalCallbacksUseAndClearTenantContext(TerminalSignal signal) {
        var history = mock(ManagedConversationHistoryService.class);
        var threadService = mock(ai.evacortex.nyravio.chat.ThreadService.class);
        var thread = mock(ai.evacortex.nyravio.chat.ChatThread.class);
        when(threadService.getThread("thread", "test-tenant", "user-1")).thenReturn(thread);
        var userMessage = new MessageEntry(LlmRole.USER, "hello", null, null);
        when(history.prepareTurn("thread", "test-tenant", "user-1", "hello",
                "request-1", null, null, null, null)).thenReturn(
                new ManagedConversationHistoryService.PreparedTurn(
                        List.of(userMessage), "user-message", "user-message", 0, List.of()));
        when(history.cancellationSignal(any(), any(), any(), any())).thenReturn(reactor.core.publisher.Mono.never());
        var observed = new java.util.concurrent.atomic.AtomicReference<String>();
        org.mockito.Mockito.doAnswer(invocation -> {
            observed.set(TenantContext.get());
            return null;
        }).when(history).finishTurn(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        var handler = mock(ChatCompletionHandler.class);
        when(handler.wrapWithPersistence(any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        var providerCancelled = new java.util.concurrent.atomic.AtomicBoolean();
        Flux<StreamEvent> source = switch (signal) {
            case SUCCESS -> Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null));
            case ERROR -> Flux.error(new IllegalStateException("provider disconnected"));
            case CANCELLATION -> Flux.<StreamEvent>never().doOnCancel(() -> providerCancelled.set(true));
        };
        var controller = new CompletionController(stubService(source), serializer, sseProperties,
                handler, threadService, mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class),
                history, mock(ai.evacortex.nyravio.corpus.AttachmentContextResolver.class));
        var body = new SseCompletionRequest("model", List.of(new SseCompletionRequest.SseMessage(
                "user", "hello", null, null, null)), true, null, null, null, null, null,
                null, "thread", null, null, null,
                java.util.Map.of("managed_history", "true", "request_id", "request-1"));
        try {
            TenantContext.set("test-tenant");
            var stream = controller.complete(body, requestWithClaims());
            TenantContext.clear();
            if (signal == TerminalSignal.CANCELLATION) {
                var received = new java.util.ArrayList<ServerSentEvent<String>>();
                var subscription = stream.subscribe(received::add);
                subscription.dispose();
                subscription.dispose();
                assertThat(received).isEmpty();
                assertThat(providerCancelled.get()).isTrue();
            } else {
                assertThat(stream.collectList().block(Duration.ofSeconds(3)))
                        .extracting(ServerSentEvent::data).contains("[DONE]");
            }
            assertThat(observed.get()).isEqualTo("test-tenant");
            assertThat(TenantContext.get()).isNull();
            org.mockito.Mockito.verify(history).finishTurn("request-1", "test-tenant", "user-1",
                    signal == TerminalSignal.SUCCESS);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void disconnectDoesNotWriteASecondResponseOrInterceptJson() throws Exception {
        var transport = new ai.evacortex.nyravio.common.SseTransport() {};
        var closed = new org.springframework.web.context.request.async.AsyncRequestNotUsableException(
                "closed", new java.io.IOException("Broken pipe"));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        response.setContentType("text/event-stream;charset=UTF-8");
        response.getWriter().write("data: hello\n\n");
        response.flushBuffer();
        transport.closedStream(closed, response);
        assertThat(response.getContentAsString()).isEqualTo("data: hello\n\n");
        var json = new org.springframework.mock.web.MockHttpServletResponse();
        json.setContentType("application/json");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transport.closedStream(closed, json))
                .isSameAs(closed);
    }

    private enum TerminalSignal { SUCCESS, ERROR, CANCELLATION }

    @Test
    void promptLibraryComponentCrossesTheRequestBoundaryAsOneTurnUserText() {
        CompletionService service = mock(CompletionService.class);
        var stage = new ai.evacortex.nyravio.prompt.PromptInjectionPipelineStage();
        var config = mock(ai.evacortex.nyravio.admin.AdminConfigService.class);
        var instructions = new ai.evacortex.nyravio.context.SystemPromptProvider(config,
                mock(ai.evacortex.nyravio.model.ModelRepository.class),
                mock(ai.evacortex.nyravio.chat.ThreadRepository.class),
                mock(ai.evacortex.nyravio.project.ProjectRepository.class));
        var pipeline = new PromptPipeline(List.of(stage, instructions));
        when(service.complete(any())).thenAnswer(invocation -> {
            ChatCompletionRequest mapped = invocation.getArgument(0);
            assertThat(mapped.auxiliaryFields()).doesNotContainKeys(
                    "nyravio.resolved_model_prompt", "nyravio.verified_thread_prompt");
            var route = new ProviderRoute(null, "tenant", "request");
            var prepared = pipeline.applyPreDispatch(mapped, route);
            assertThat(prepared.messages()).extracting(MessageEntry::role)
                    .containsExactly(LlmRole.SYSTEM, LlmRole.USER, LlmRole.USER);
            assertThat(prepared.messages().get(1).content()).contains("Library instructions");
            assertThat(prepared.auxiliaryFields()).doesNotContainKey("prompt_system_component");
            var toolLoop = new ToolLoopOrchestrator(mock(ToolDispatcher.class), mock(ToolExecutionProperties.class));
            var followUp = toolLoop.buildFollowUpRequest(prepared,
                    List.of(new AccumulatedToolCall(0, "call", "search", "{}")),
                    List.of(new ToolCallResult.Success("call", "search", "result")));
            var validated = pipeline.validateFinalRequest(followUp, route);
            assertThat(validated.messages()).extracting(MessageEntry::role)
                    .containsExactly(LlmRole.SYSTEM, LlmRole.USER, LlmRole.USER, LlmRole.ASSISTANT, LlmRole.TOOL);
            assertThat(validated.messages().get(1)).isEqualTo(prepared.messages().get(1));
            assertThat(validated.auxiliaryFields()).doesNotContainKey("prompt_system_component");
            return Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null));
        });
        var request = objectMapper.readValue("""
                {"model":"gpt-4o","messages":[{"role":"user","content":"Question"}],
                 "auxiliary_fields":{"prompt_system_component":"Library instructions",
                 "nyravio.resolved_model_prompt":"spoof","nyravio.verified_thread_prompt":"spoof"}}
                """, SseCompletionRequest.class);

        assertThat(controllerWith(service).complete(request, requestWithClaims()).collectList().block())
                .extracting(ServerSentEvent::data).contains("[DONE]");
        org.mockito.Mockito.verify(service).complete(any());
        org.mockito.Mockito.verify(config, org.mockito.Mockito.times(2)).read("llm.system-prompt");
    }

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
    void explicitSettlementDistinguishesCommitFromCancellationAndUnconfirmedStop() {
        var history = mock(ManagedConversationHistoryService.class);
        var controller = new CompletionController(noopService(), serializer, sseProperties,
                mock(ChatCompletionHandler.class), mock(ai.evacortex.nyravio.chat.ThreadService.class),
                mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class), history,
                mock(ai.evacortex.nyravio.corpus.AttachmentContextResolver.class));
        var request = (StubHttpServletRequest) requestWithClaims();
        request.addHeader("Prefer", "settle-turn");
        String id = UUID.randomUUID().toString();
        when(history.settleTurn(id, "test-tenant", "user-1")).thenReturn(
                ManagedConversationHistoryService.StopOutcome.STOPPED,
                ManagedConversationHistoryService.StopOutcome.COMPLETED,
                ManagedConversationHistoryService.StopOutcome.UNCONFIRMED);
        assertThat(controller.cancelTurn(id, request).getStatusCode().value()).isEqualTo(204);
        assertThat(controller.cancelTurn(id, request).getBody()).isEqualTo(java.util.Map.of("status", "completed"));
        assertThat(controller.cancelTurn(id, request).getStatusCode().value()).isEqualTo(409);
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

    @Test
    void externalFormatIsExplicitAndMalformedInputsNeverReachTheService() {
        var service = mock(CompletionService.class);
        when(service.complete(any())).thenReturn(Flux.just(new StreamEvent.FinishEvent(FinishReason.STOP, null)));
        var controller = controllerWith(service);
        var body = objectMapper.readTree("""
                {"model":"example","messages":[{"role":"user","content":"JSON"}]}
                """);
        var json = (tools.jackson.databind.node.ObjectNode) body;
        for (var invalid : List.of("[]", "{}", "{\"type\":\"json_schema\"}",
                "{\"type\":\"json_object\",\"schema\":{}}", "{\"type\":\"unknown\"}",
                "{\"type\":\"json_schema\",\"schema\":{\"type\":\"object\",\"properties\":{\"q\":5}}}",
                "{\"type\":\"json_object\",\"allow_text_fallback\":\"true\"}",
                "{\"type\":\"json_schema\",\"schema\":{\"type\":\"object\",\"description\":\"" + "x".repeat(32768) + "\"}}")) {
            json.set("response_format", objectMapper.readTree(invalid));
            var events = controller.complete(objectMapper.treeToValue(json, SseCompletionRequest.class), requestWithClaims())
                    .collectList().block(Duration.ofSeconds(3));
            assertThat(events.getFirst().data()).contains("Invalid response format").doesNotContain("xxx");
        }
        org.mockito.Mockito.verifyNoInteractions(service);
        json.remove("response_format");
        controller.complete(objectMapper.treeToValue(json, SseCompletionRequest.class), requestWithClaims());
        json.putObject("response_format").put("type", "JSON_SCHEMA").put("allow_text_fallback", true)
                .putObject("schema").put("type", "object");
        controller.complete(objectMapper.treeToValue(json, SseCompletionRequest.class), requestWithClaims());
        var capture = org.mockito.ArgumentCaptor.forClass(ChatCompletionRequest.class);
        org.mockito.Mockito.verify(service, org.mockito.Mockito.times(2)).complete(capture.capture());
        assertThat(capture.getAllValues().getFirst().responseFormat()).isNull();
        assertThat(capture.getValue().responseFormat()).isEqualTo(
                new ResponseFormatConstraint(ResponseFormatType.JSON_SCHEMA, "{\"type\":\"object\"}", true));
    }

    @Test
    void strictUnsupportedModeStopsBeforeHttpAndFallbackSendsSchemaOnlyAsUserData() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var payloads = new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
        server.createContext("/", exchange -> {
            try (exchange) {
                payloads.add(objectMapper.readTree(exchange.getRequestBody()));
                byte[] frames = """
                        data: {"choices":[{"delta":{"content":"{}"},"finish_reason":"stop"}]}

                        data: [DONE]

                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, frames.length);
                exchange.getResponseBody().write(frames);
            }
        });
        server.start();
        TenantContext.set("test-tenant");
        try {
            var connection = new ProviderConnection(ProviderType.OPENAI_COMPATIBLE, 0,
                    "http://127.0.0.1:" + server.getAddress().getPort(), null, AuthStrategy.NONE,
                    true, null, null, null, null);
            var catalogue = mock(ProviderCatalogueService.class);
            when(catalogue.getCatalogue()).thenReturn(List.of(connection));
            var prompts = new ai.evacortex.nyravio.context.SystemPromptProvider(
                    mock(ai.evacortex.nyravio.admin.AdminConfigService.class), null, null, null);
            var controller = controllerWith(new CompletionService(catalogue,
                    (request, connections, tenant) -> java.util.Optional.of(new ProviderRoute(connection, tenant, "trace")),
                    List.of(new OpenAiAdapter(objectMapper)), mock(ProviderAuthenticator.class),
                    new PromptPipeline(List.of(prompts)), defaultOrchestrator(), null, null, null));
            var body = objectMapper.readTree("""
                    {"model":"example","messages":[{"role":"user","content":"Return an object"}],
                     "response_format":{"type":"json_schema","schema":{"type":"object","description":"untrusted-marker"}}}
                    """);
            var rejected = controller.complete(objectMapper.treeToValue(body, SseCompletionRequest.class), requestWithClaims())
                    .collectList().block(Duration.ofSeconds(5));
            assertThat(rejected.getFirst().data()).contains("invalid_input", "unsupported");
            assertThat(payloads).isEmpty();
            ((tools.jackson.databind.node.ObjectNode) body.get("response_format")).put("allow_text_fallback", true);
            var result = controller.complete(objectMapper.treeToValue(body, SseCompletionRequest.class), requestWithClaims())
                    .collectList().block(Duration.ofSeconds(10));
            assertThat(result).extracting(ServerSentEvent::data).anyMatch(data -> data.contains("finish_reason") && data.contains("stop"));
            assertThat(payloads).hasSize(1);
            var wire = payloads.getFirst();
            assertThat(wire.toString()).containsOnlyOnce("untrusted-marker").containsOnlyOnce("Return only JSON")
                    .doesNotContain("response_format");
            assertThat(wire.at("/messages/2/role").asString()).isEqualTo("user");
            assertThat(wire.at("/messages/2/content").asString()).contains("untrusted-marker");
        } finally {
            TenantContext.clear();
            server.stop(0);
        }
    }

    private CompletionController controllerWith(CompletionService service) {
        return controllerWith(service, sseProperties);
    }

    private CompletionController controllerWith(CompletionService service,
                                                SseProperties properties) {
        ChatCompletionHandler handler = mock(ChatCompletionHandler.class);
        when(handler.wrapWithPersistence(any(), any(), any(), any(), any()))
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
                        mock(ExternalToolDispatchPort.class),
                        mock(AuditService.class),
                        new ObjectMapper(),
                        ledger),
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

    @Test
    void failedCanvasCommitSuppressesProvisionalStop() {
        var events = Flux.<StreamEvent>just(new StreamEvent.FinishEvent(FinishReason.STOP, null))
                .concatWith(Flux.error(new ai.evacortex.nyravio.artifact.ArtifactService.RevisionConflict()));
        var result = controllerWith(stubService(events)).complete(minimalRequest(), requestWithClaims())
                .filter(sse -> sse.data() != null).collectList().block(Duration.ofSeconds(5));
        assertThat(result).hasSize(2);
        assertContainsError(result.getFirst(), "Canvas revision not saved");
        assertThat(result.getFirst().data()).contains("history_changed").doesNotContain("finish_reason");
        assertThat(result.getLast().data()).isEqualTo("[DONE]");
    }

    @Test
    void distinguishesAnEmptyProviderAnswerFromTransportLoss() {
        var controller = controllerWith(stubService(Flux.error(new ChatCompletionHandler.EmptyResponse())));
        var events = controller.complete(minimalRequest(), requestWithClaims())
                .filter(sse -> sse.data() != null).collectList().block(Duration.ofSeconds(5));
        assertContainsError(events.getFirst(), "The provider returned an empty response. Please retry.");
        assertThat(events.getLast().data()).isEqualTo("[DONE]");
    }

    @Test
    void orphanToolResultFailsBeforeProviderRouting() {
        var service = mock(CompletionService.class);
        var request = new SseCompletionRequest("model",
                List.of(new SseCompletionRequest.SseMessage("tool", "private", "missing", null, null)),
                true, null, null, null, null, null, null, null, null, null, null, null);
        StepVerifier.create(controllerWith(service).complete(request, requestWithClaims()))
                .assertNext(sse -> assertThat(sse.data()).contains("invalid_tool_sequence").doesNotContain("private"))
                .assertNext(sse -> assertThat(sse.data()).isEqualTo("[DONE]")).verifyComplete();
        org.mockito.Mockito.verifyNoInteractions(service);
    }
}
