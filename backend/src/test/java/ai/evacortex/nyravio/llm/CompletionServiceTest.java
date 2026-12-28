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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import ai.evacortex.nyravio.tool.DefaultToolDispatcher;

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import reactor.test.StepVerifier;

@SpringBootTest
@ActiveProfiles("test")
class CompletionServiceTest {

    @Autowired
    private ProviderCatalogueService catalogueService;

    @Autowired
    private LlmRouter router;

    @Autowired
    private AdminConfigRepository adminConfigRepository;

    @Autowired
    private ProviderAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void tearDown() {
        catalogueService.clearCache();
        adminConfigRepository.deleteAll();
        TenantContext.clear();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"model", "provider", "thread", "project", "disabled", "missing", "other-tenant", "ceiling", "capabilities"})
    void dispatchRechecksModelProjectAndConversationBeforeSendingAContinuation(String revoked) throws Exception {
        var models = mock(ai.evacortex.nyravio.model.ModelRepository.class);
        var modelService = mock(ai.evacortex.nyravio.model.ModelService.class);
        var threads = mock(ai.evacortex.nyravio.chat.ThreadService.class);
        var projects = mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class);
        var users = mock(ai.evacortex.nyravio.identity.UserRepository.class);
        var principal = new ai.evacortex.nyravio.identity.User("test-tenant", "user@example.test", "User",
                "hash", ai.evacortex.nyravio.identity.Role.USER);
        var disabled = new ai.evacortex.nyravio.identity.User("test-tenant", "user@example.test", "User",
                "hash", ai.evacortex.nyravio.identity.Role.USER);
        disabled.setEnabled(false);
        var nextPrincipal = switch (revoked) {
            case "disabled" -> java.util.Optional.of(disabled);
            case "missing" -> java.util.Optional.<ai.evacortex.nyravio.identity.User>empty();
            case "other-tenant" -> java.util.Optional.of(new ai.evacortex.nyravio.identity.User(
                    "another-tenant", "user@example.test", "User", "hash", ai.evacortex.nyravio.identity.Role.USER));
            default -> java.util.Optional.of(principal);
        };
        when(users.findById("user")).thenReturn(java.util.Optional.of(principal), nextPrincipal);
        var model = new ai.evacortex.nyravio.model.RegisteredModel(
                "test-tenant", "user", "Model", "provider-model");
        var thread = mock(ai.evacortex.nyravio.chat.ChatThread.class);
        when(thread.getProjectId()).thenReturn("project");
        when(threads.getThread("thread", "test-tenant", "user")).thenReturn(thread);
        when(modelService.getModel("model", "test-tenant", "user", ai.evacortex.nyravio.identity.Role.USER))
                .thenReturn(model);
        when(projects.canAccess("test-tenant", "user", "project")).thenReturn(true, !"project".equals(revoked));
        if ("model".equals(revoked)) {
            when(modelService.getModel("model", "test-tenant", "user", ai.evacortex.nyravio.identity.Role.USER))
                    .thenReturn(model).thenThrow(new ai.evacortex.nyravio.model.ModelNotFoundException());
        }
        if ("thread".equals(revoked)) {
            when(threads.getThread("thread", "test-tenant", "user"))
                    .thenReturn(thread).thenThrow(new IllegalStateException("Conversation unavailable"));
        }
        var pipeline = new PromptPipeline(List.of(
                new DispatchAuthorizationStage(models, modelService, threads, projects, users, catalogueService)));
        var http = mock(java.net.http.HttpClient.class);
        when(http.send(any(), any())).thenAnswer(invocation -> {
            var response = mock(java.net.http.HttpResponse.class);
            when(response.statusCode()).thenReturn(200);
            when(response.body()).thenReturn(java.io.InputStream.nullInputStream());
            return response;
        });
        var adapter = new StubLlmAdapter();
        var service = new CompletionService(catalogueService, router, List.of(adapter), authenticator,
                pipeline, defaultOrchestrator(), null, null, null, http);
        var route = new ProviderRoute(new ProviderConnection(ProviderType.LOCAL, 0,
                "http://localhost:11434", null, AuthStrategy.NONE, true, null, null, null, null),
                "test-tenant", "test-request");
        catalogueService.saveCatalogue(List.of(route.connection()), "user");
        var initial = new ChatCompletionRequest("provider-model",
                List.of(new MessageEntry(LlmRole.USER, "Question", null, null)), true, null, 4096, List.of(),
                null, null, null, new RequestMetadata("user", "project", "test-request", ai.evacortex.nyravio.identity.Role.ADMIN),
                java.util.Map.of("chat_id", "thread", PipelineRequestKeys.RESOLVED_MODEL_ID, "model"));

        var events = service.dispatch(initial, route, adapter).collectList().block(java.time.Duration.ofSeconds(10));
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.ValidatedAuxEvent state
                && state.request() != null && state.request().messages().equals(initial.messages())
                && state.request().metadata().role() == ai.evacortex.nyravio.identity.Role.USER);
        var continuation = defaultOrchestrator().buildFollowUpRequest(initial,
                List.of(new AccumulatedToolCall(0, "call", "lookup", "{}")),
                List.of(new ToolCallResult.Success("call", "lookup", "result")));
        if ("ceiling".equals(revoked)) model.setMaxOutputTokens(1024);
        if ("capabilities".equals(revoked)) model.setCapabilities("STRUCTURED_OUTPUT_JSON");
        if ("provider".equals(revoked)) catalogueService.saveCatalogue(List.of(), "user");
        StepVerifier.create(service.dispatch(continuation, route, adapter))
                .expectNextMatches(event -> event instanceof StreamEvent.FinishEvent finish
                        && finish.reason() == FinishReason.ERROR)
                .verifyComplete();
        org.mockito.Mockito.verify(http).send(any(), any());
        boolean rejectedPrincipal = List.of("disabled", "missing", "other-tenant").contains(revoked);
        org.mockito.Mockito.verify(threads, org.mockito.Mockito.times(List.of("model", "provider", "ceiling", "capabilities").contains(revoked) || rejectedPrincipal ? 1 : 2))
                .getThread("thread", "test-tenant", "user");
        org.mockito.Mockito.verify(modelService, org.mockito.Mockito.times(rejectedPrincipal ? 1 : 2))
                .getModel("model", "test-tenant", "user", ai.evacortex.nyravio.identity.Role.USER);
    }

    @Test
    void unscopedInternalDispatchDoesNotNeedAUserAccount() {
        var users = mock(ai.evacortex.nyravio.identity.UserRepository.class);
        var stage = new DispatchAuthorizationStage(mock(ai.evacortex.nyravio.model.ModelRepository.class),
                mock(ai.evacortex.nyravio.model.ModelService.class), mock(ai.evacortex.nyravio.chat.ThreadService.class),
                mock(ai.evacortex.nyravio.project.ProjectAccessPolicy.class), users, catalogueService);
        var request = new ChatCompletionRequest("internal-model",
                List.of(new MessageEntry(LlmRole.USER, "Summarize", null, null)), true,
                null, null, List.of(), null, null, null, null, null);
        assertThat(stage.beforeModelDispatch(request, new ProviderRoute(null, "test-tenant", "internal"))
                .metadata()).isNull();
        org.mockito.Mockito.verifyNoInteractions(users);
    }

    @Test
    void completeThrowsWhenNoCatalogueConfigured() {
        CompletionService service = new CompletionService(
                catalogueService, router, List.of(), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);

        ChatCompletionRequest request = minimalRequest();

        assertThatThrownBy(() -> service.complete(request))
                .isInstanceOf(NoProviderConfiguredException.class)
                .hasMessageContaining("gpt-4o");
    }

    @Test
    void completeThrowsWhenNoAdapterForProviderType() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "sk-key",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null)), "admin");

        CompletionService service = new CompletionService(
                catalogueService, router, List.of(), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);

        assertThatThrownBy(() -> service.complete(minimalRequest()))
                .isInstanceOf(NoAdapterConfiguredException.class)
                .hasMessageContaining("OPENAI_COMPATIBLE");
    }

    @Test
    void completeResolvesRouteAndReturnsFlux() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.LOCAL, 0,
                        "http://localhost:11434", null,
                        AuthStrategy.NONE, true,
                        null, null, null, null)), "admin");

        StubLlmAdapter stub = new StubLlmAdapter();
        CompletionService service = new CompletionService(
                catalogueService, router, List.of(stub), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);

        StepVerifier.create(service.complete(minimalRequest()))
                .expectNext(new StreamEvent.UsageReport(null, null, null, null, null, 0))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void completeThrowsWithoutTenantContext() {
        TenantContext.clear();

        CompletionService service = new CompletionService(
                catalogueService, router, List.of(), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);

        assertThatThrownBy(() -> service.complete(minimalRequest()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void completionServiceInitializesWithEmptyAdapterList() {
        CompletionService service = new CompletionService(
                catalogueService, router, List.of(), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);
        assertThat(service).isNotNull();
    }

    @Test
    void activeProviderOutlivesReadTimeout() {
        var delta = new StreamEvent.ContentDelta("html");
        var finish = new StreamEvent.FinishEvent(FinishReason.STOP, null);
        StepVerifier.withVirtualTime(() -> timedDispatch(() -> reactor.core.publisher.Flux
                        .interval(java.time.Duration.ofSeconds(50)).take(3)
                        .map(i -> (StreamEvent) delta).concatWithValues(finish), 120, 60))
                .thenAwait(java.time.Duration.ofSeconds(151))
                .expectNext(delta, delta, delta, finish)
                .expectComplete().verify(java.time.Duration.ofSeconds(5));
    }

    @Test
    void socketDeadlineWinningTheRaceUsesTheSameProgressAsTheWatchdog() {
        var failure = reactor.core.publisher.Flux.<StreamEvent>error(
                new java.net.SocketTimeoutException("private endpoint"));
        var delta = new StreamEvent.ContentDelta("started");
        StepVerifier.create(timedDispatch(() -> failure, 5, 30))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.ERROR, "Provider first response timed out"))
                .verifyComplete();
        StepVerifier.create(timedDispatch(() -> failure.startWith(delta), 5, 30))
                .expectNext(delta, new StreamEvent.FinishEvent(FinishReason.ERROR, "Provider stream idle timeout"))
                .verifyComplete();
    }

    @Test
    void firstOutputTimeoutIgnoresEmptyDeltasAndAllowsFreshRetry() {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        var empty = new StreamEvent.ContentDelta("");
        var success = new StreamEvent.FinishEvent(FinishReason.STOP, null);
        StepVerifier.withVirtualTime(() -> {
            var dispatch = timedDispatch(() -> attempts.incrementAndGet() == 1
                    ? reactor.core.publisher.Flux.just((StreamEvent) empty)
                            .delayElements(java.time.Duration.ofSeconds(4))
                            .concatWith(reactor.core.publisher.Flux.never())
                            .doOnCancel(() -> cancelled.set(true))
                    : reactor.core.publisher.Flux.just(success), 5, 30);
            return dispatch.concatWith(dispatch);
        }).thenAwait(java.time.Duration.ofSeconds(6))
                .expectNext(empty, new StreamEvent.FinishEvent(FinishReason.ERROR,
                        "Provider first response timed out"), success)
                .expectComplete().verify(java.time.Duration.ofSeconds(5));
        assertThat(cancelled).isTrue();
        assertThat(attempts).hasValue(2);
    }

    @Test
    void streamIdleDeadlineStartsWithReasoningAndResetsOnToolProgress() {
        var reasoning = new StreamEvent.ThinkingDelta("thinking");
        var tool = new StreamEvent.ToolCallDelta(0, "id", "lookup", "{");
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        StepVerifier.withVirtualTime(() -> timedDispatch(() -> reactor.core.publisher.Flux
                        .<StreamEvent>just(reasoning, tool).delayElements(java.time.Duration.ofSeconds(4))
                        .concatWith(reactor.core.publisher.Flux.never()).doOnCancel(() -> cancelled.set(true)),
                        30, 5))
                .thenAwait(java.time.Duration.ofSeconds(8)).expectNext(reasoning, tool)
                .expectNoEvent(java.time.Duration.ofSeconds(4))
                .thenAwait(java.time.Duration.ofSeconds(2))
                .expectNext(new StreamEvent.FinishEvent(FinishReason.ERROR, "Provider stream idle timeout"))
                .expectComplete().verify(java.time.Duration.ofSeconds(5));
        assertThat(cancelled).isTrue();
    }

    private reactor.core.publisher.Flux<StreamEvent> timedDispatch(
            java.util.function.Supplier<reactor.core.publisher.Flux<StreamEvent>> output,
            long read, long idle) {
        var response = mock(java.net.http.HttpResponse.class);
        when(response.body()).thenReturn(java.io.InputStream.nullInputStream());
        when(response.statusCode()).thenReturn(200);
        var http = mock(java.net.http.HttpClient.class);
        try {
            when(http.send(any(), any())).thenReturn(response);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        var adapter = new StubLlmAdapter() {
            @Override public reactor.core.publisher.Flux<StreamEvent> translateStream(ProviderRoute route,
                    java.io.InputStream stream) {
                return output.get();
            }
        };
        var service = new CompletionService(catalogueService, router, List.of(adapter), authenticator,
                new PromptPipeline(List.of()), defaultOrchestrator(), null, null, null, http);
        var route = new ProviderRoute(new ProviderConnection(ProviderType.LOCAL, 0,
                "http://localhost:11434", null, AuthStrategy.NONE, true,
                null, null, null, new ConnectionTimeouts(1L, read, idle)), "test-tenant", "timeout");
        return service.dispatch(minimalRequest(), route, adapter)
                .filter(e -> !(e instanceof StreamEvent.ValidatedToolsEvent || e instanceof StreamEvent.ValidatedAuxEvent));
    }

    @Test
    void continuousOutputCannotExtendGenerationDeadlineOrLeakResponse() throws Exception {
        var cancelled = new java.util.concurrent.CountDownLatch(1);
        var closed = new java.util.concurrent.CountDownLatch(1);
        var body = new java.io.ByteArrayInputStream(new byte[0]) {
            @Override public void close() { closed.countDown(); }
        };
        var response = mock(java.net.http.HttpResponse.class);
        when(response.body()).thenReturn(body);
        when(response.statusCode()).thenReturn(200);
        var http = mock(java.net.http.HttpClient.class);
        when(http.send(any(), any())).thenReturn(response);
        var adapter = new StubLlmAdapter() {
            @Override public reactor.core.publisher.Flux<StreamEvent> translateStream(ProviderRoute route,
                    java.io.InputStream stream) {
                return reactor.core.publisher.Flux.interval(java.time.Duration.ofMillis(20))
                        .map(ignored -> (StreamEvent) new StreamEvent.ContentDelta("x"))
                        .doOnCancel(cancelled::countDown);
            }
        };
        var service = new CompletionService(catalogueService, router, List.of(adapter), authenticator,
                new PromptPipeline(List.of()), defaultOrchestrator(), null, null, null, http);
        var route = new ProviderRoute(new ProviderConnection(ProviderType.LOCAL, 0,
                "http://localhost:11434", null, AuthStrategy.NONE, true,
                null, null, null, new ConnectionTimeouts(1L, 1L, null)), "test-tenant", "timeout");
        var events = defaultOrchestrator().execute(minimalRequest(), route, adapter,
                new ToolDispatchContext("test-tenant", "user-1", null, "corr-1", null),
                service::dispatch, new ToolLoopLimits(5, 5, 10, 1))
                .collectList().block(java.time.Duration.ofSeconds(5));
        assertThat(events).anyMatch(event -> event instanceof StreamEvent.ContentDelta);
        assertThat(events.getLast()).isEqualTo(new StreamEvent.FinishEvent(FinishReason.LIMIT_REACHED, "Execution deadline exceeded"));
        assertThat(cancelled.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(closed.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void cancellationAbortsAChunkedExchangeWithoutWaitingForAnotherToken() throws Exception {
        try (var listener = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
             var transport = new ai.evacortex.nyravio.net.SsrfSafeTransport()) {
            listener.setSoTimeout(5000);
            var adapter = new LocalAdapter(new tools.jackson.databind.ObjectMapper());
            var service = new CompletionService(catalogueService, router, List.of(adapter), authenticator,
                    new PromptPipeline(List.of()), defaultOrchestrator(), null, null, null,
                    null, null, transport, null, null);
            var route = new ProviderRoute(new ProviderConnection(ProviderType.LOCAL, 0,
                    "http://127.0.0.1:" + listener.getLocalPort(), null, AuthStrategy.NONE, true,
                    null, null, null, null), "test-tenant", "cancel-stream");
            var received = new java.util.concurrent.CountDownLatch(1);
            var subscription = service.dispatch(minimalRequest(), route, adapter)
                    .ofType(StreamEvent.ContentDelta.class)
                    .subscribe(event -> received.countDown());
            try (var peer = listener.accept()) {
                peer.setSoTimeout(5000);
                var input = new java.io.BufferedReader(new java.io.InputStreamReader(
                        peer.getInputStream(), java.nio.charset.StandardCharsets.ISO_8859_1));
                int length = -1;
                for (String line; !(line = input.readLine()).isEmpty();) {
                    if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                        length = Integer.parseInt(line.substring(15).trim());
                    }
                }
                assertThat(length).isPositive();
                for (int i = 0; i < length; i++) assertThat(input.read()).isNotNegative();
                String token = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"first\"}}]}\n\n";
                String response = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                        + Integer.toHexString(token.length()) + "\r\n" + token + "\r\n";
                peer.getOutputStream().write(response.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                assertThat(received.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                // Leave the body open. Even if dispose blocks on a graceful
                // drain, the peer must be able to time out and release it.
                var cancellation = Thread.startVirtualThread(subscription::dispose);
                try {
                    assertThat(input.read()).isEqualTo(-1);
                } catch (java.net.SocketException reset) {
                    // An abortive close signals RST instead of EOF. A read timeout
                    // is a SocketTimeoutException and still fails this test.
                    assertThat(reset.getMessage()).containsIgnoringCase("reset");
                }
                assertThat(cancellation.join(java.time.Duration.ofSeconds(5))).isTrue();
            } finally {
                subscription.dispose();
            }
        }
    }

    @Test
    void cancellationClosesResponseAcquiredAfterSubscriberHasGone() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var closed = new java.util.concurrent.CountDownLatch(1);
        var body = new java.io.ByteArrayInputStream(new byte[0]) {
            @Override public void close() { closed.countDown(); }
        };
        var response = mock(java.net.http.HttpResponse.class);
        when(response.body()).thenReturn(body);
        var http = mock(java.net.http.HttpClient.class);
        when(http.send(any(), any())).thenAnswer(ignored -> {
            entered.countDown();
            boolean interrupted = false;
            while (true) {
                try { release.await(); break; }
                catch (InterruptedException cancelled) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return response;
        });
        var adapter = new StubLlmAdapter();
        var service = new CompletionService(catalogueService, router, List.of(adapter), authenticator,
                new PromptPipeline(List.of()), defaultOrchestrator(), null, null, null, http);
        var route = new ProviderRoute(new ProviderConnection(ProviderType.LOCAL, 0,
                "http://localhost:11434", null, AuthStrategy.NONE, true,
                null, null, null, null), "test-tenant", "cancel-race");
        var subscription = service.dispatch(minimalRequest(), route, adapter).subscribe();
        try {
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            subscription.dispose();
        } finally { release.countDown(); }
        assertThat(closed.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void dispatchAppliesReadTimeoutFromConnection() throws Exception {
        var timeouts = new ConnectionTimeouts(5L, 45L, null);
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.LOCAL, 0,
                        "http://localhost:11434", null,
                        AuthStrategy.NONE, true,
                        null, null, null, timeouts)), "admin");

        java.net.http.HttpClient mockHttp = mock(java.net.http.HttpClient.class);
        when(mockHttp.send(any(), any())).thenAnswer(inv -> {
            java.net.http.HttpRequest req = inv.getArgument(0);
            assertThat(req.timeout()).isPresent();
            assertThat(req.timeout().get())
                    .isEqualTo(java.time.Duration.ofSeconds(45));
            var response = mock(java.net.http.HttpResponse.class);
            when(response.statusCode()).thenReturn(500);
            when(response.body()).thenReturn(java.io.InputStream.nullInputStream());
            return response;
        });

        StubLlmAdapter stub = new StubLlmAdapter();
        CompletionService service = new CompletionService(
                catalogueService, router, List.of(stub), authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null, mockHttp);

        StepVerifier.create(service.complete(minimalRequest()))
                .expectNext(new StreamEvent.UsageReport(null, null, null, null, null, 0))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void completionServiceInitializesWithNullAdapterList() {
        CompletionService service = new CompletionService(
                catalogueService, router, null, authenticator,
                new PromptPipeline(List.of()),
                defaultOrchestrator(), null, null, null);
        assertThat(service).isNotNull();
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
                        new tools.jackson.databind.ObjectMapper(),
                        ledger),
                new ToolExecutionProperties(64, 10, 30, 120));
    }

    private static ChatCompletionRequest minimalRequest() {
        return new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null,
                new RequestMetadata("test-user", null, "corr"),
                null);
    }
}
