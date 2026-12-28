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
import static org.mockito.Mockito.mock;

import ai.evacortex.nyravio.tenant.TenantContext;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ProviderExchangeTest {
    private final ObjectMapper json = new ObjectMapper();

    @org.junit.jupiter.api.Test
    void nativePartsCannotBeClaimedByReconstructedHistoryOrAnotherExecution() {
        var connection = new ProviderConnection(ProviderType.GOOGLE, 0, "https://example.test", null,
                AuthStrategy.NONE, true, null, null, null, null);
        var owner = new ProviderRoute(connection, "tenant", "trace");
        var state = new ProviderContinuation(owner, "model");
        var assistant = new MessageEntry(LlmRole.ASSISTANT, null, null, "[]");
        state.stage(json.createArrayNode().add("private"));
        state.bind(List.of(assistant), List.of());
        assertThat(state.parts(assistant)).isNotNull();
        assertThat(state.parts(assistant.withRole(LlmRole.ASSISTANT))).isNull();
        assertThat(state.extraTokens(CharSequence::length)).isPositive();
        for (var route : List.of(new ProviderRoute(connection, "other", "trace"),
                new ProviderRoute(connection, "tenant", "other"),
                new ProviderRoute(connection.withCredential(null), "tenant", "trace"))) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> state.check(route, "model", ProviderType.GOOGLE))
                    .isInstanceOf(IllegalStateException.class);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> state.check(owner, "other", ProviderType.GOOGLE))
                .isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> state.check(owner, "model", ProviderType.ANTHROPIC))
                .isInstanceOf(IllegalStateException.class);
        state.close();
        assertThat(state.parts(assistant)).isNull();
        assertThat(state.extraTokens(CharSequence::length)).isZero();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> state.check(owner, "model", ProviderType.GOOGLE))
                .isInstanceOf(IllegalStateException.class);
    }

    @org.junit.jupiter.api.Test
    void malformedDefinitionProducesNoReceiptOrExchange() {
        var http = mock(java.net.http.HttpClient.class);
        var auth = mock(ProviderAuthenticator.class);
        TenantContext.set("tenant");
        try {
            for (var adapter : List.of(new GoogleAdapter(json), new AnthropicAdapter(json),
                    new OpenAiAdapter(json), new LocalAdapter(json))) {
                var service = new CompletionService(null, null, List.of(adapter), auth,
                        new PromptPipeline(List.of()), null, null, null, null, http);
                var connection = new ProviderConnection(adapter.providerType(), 0, "http://127.0.0.1",
                        null, AuthStrategy.NONE, true, null, null, null, null);
                var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.USER, "q", null, null)),
                        true, null, 512, List.of(new ToolDefinition("lookup", "Read", "{")),
                        null, null, null, null, null);
                var result = service.dispatch(request, new ProviderRoute(connection, "tenant", "trace"), adapter)
                        .collectList().block(Duration.ofSeconds(5));
                assertThat(result).containsExactly(StreamEvent.FinishEvent.failed(StreamEvent.Failure.INVALID_INPUT));
            }
            org.mockito.Mockito.verifyNoInteractions(http, auth);
        } finally {
            TenantContext.clear();
        }
    }

    @ParameterizedTest
    @EnumSource(ProviderType.class)
    void parallelToolsRoundTripOverHttp(ProviderType protocol) throws Exception {
        exchange(protocol, false);
        exchange(protocol, true);
    }

    @ParameterizedTest
    @EnumSource(ProviderType.class)
    void refreshesMandatoryPolicyAcrossNativeRoundsAndBackgroundCalls(ProviderType protocol, @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var config = mock(ai.evacortex.nyravio.admin.AdminConfigService.class);
        var revision = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.when(config.read("llm.system-prompt")).thenAnswer(call ->
                java.util.Optional.of(json.createObjectNode().put("policy", "Rule-" + revision.get())));
        var models = org.mockito.Mockito.mock(ai.evacortex.nyravio.model.ModelRepository.class);
        org.mockito.Mockito.when(models.findByIdAndTenantId("registered", "tenant"))
                .thenReturn(java.util.Optional.of(org.mockito.Mockito.mock(ai.evacortex.nyravio.model.RegisteredModel.class)));
        var prompts = new ai.evacortex.nyravio.context.SystemPromptProvider(config,
                models,
                org.mockito.Mockito.mock(ai.evacortex.nyravio.chat.ThreadRepository.class), null);
        var settings = new ai.evacortex.nyravio.context.ContextEngineProperties(
                true, 128000, 0, 20, 5, 0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var assembler = new ai.evacortex.nyravio.context.ContextAssembler(settings,
                new ai.evacortex.nyravio.context.BudgetPlanner(settings),
                new ai.evacortex.nyravio.context.TelemetryRingBuffer(200, 3600000), List.of(), null);
        var pipeline = new PromptPipeline(List.of(prompts, new PipelineStage() {
            public int priority() { return Integer.MAX_VALUE; }
            public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
                return assembler.assemble(request, route);
            }
            public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
                return assembler.ensureWithinBudget(request, route);
            }
        }));
        var requests = new CopyOnWriteArrayList<String>();
        var file = dir.resolve("credential");
        var verified = new CopyOnWriteArrayList<Boolean>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                if (protocol == ProviderType.LOCAL) {
                    verified.add(("Bearer " + java.nio.file.Files.readString(file))
                            .equals(exchange.getRequestHeaders().getFirst("Authorization")));
                    java.nio.file.Files.writeString(file, java.util.UUID.randomUUID().toString());
                }
                requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = stream(protocol, requests.size()).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        TenantContext.set("tenant");
        try {
            LlmAdapter adapter = switch (protocol) {
                case GOOGLE -> new GoogleAdapter(json);
                case ANTHROPIC -> new AnthropicAdapter(json);
                case OPENAI_COMPATIBLE -> new OpenAiAdapter(json);
                case LOCAL -> new LocalAdapter(json);
            };
            var connection = new ProviderConnection(protocol, 0, "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, protocol == ProviderType.LOCAL ? AuthStrategy.BEARER_TOKEN : AuthStrategy.NONE,
                    true, null, null, null, null, protocol == ProviderType.LOCAL);
            java.nio.file.Files.writeString(file, java.util.UUID.randomUUID().toString());
            var auth = new ProviderAuthenticator(new ProviderSecrets(List.of(new ProviderSecrets.Binding(
                    "tenant", 0, protocol, connection.baseUrl(), connection.authStrategy(), "file:" + file))),
                    new ai.evacortex.nyravio.secret.SecretResolutionService(
                            List.of(new ai.evacortex.nyravio.secret.FileSecretResolver()),
                            new ai.evacortex.nyravio.secret.SecretProperties(false)));
            var route = new ProviderRoute(connection, "tenant", "trace");
            var loop = new ToolLoopOrchestrator((call, context) -> {
                if (call.toolCallId().equals("a") || call.toolCallId().equals("c")) revision.incrementAndGet();
                return CompletableFuture.completedFuture(new ToolCallResult.Success(call.toolCallId(), call.name(), "ok"));
            }, new ToolExecutionProperties(4, 5, 10, 60));
            var service = new CompletionService(null, null, List.of(adapter), auth,
                    pipeline, loop, null, null, null);
            var input = List.of(new MessageEntry(LlmRole.USER, "Question", null, null));
            var request = new ChatCompletionRequest("registered", input, true, null, null,
                    List.of(new ToolDefinition("lookup", "Read", "{\"type\":\"object\"}")), null, null, null, null, java.util.Map.of(
                            "chat_id", "thread", PipelineRequestKeys.RESOLVED_MODEL_ID, "registered",
                            PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW, "1000000",
                            PipelineRequestKeys.MODEL_OUTPUT_LIMIT, "128000",
                            PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
            var prepared = pipeline.applyPreDispatch(request, route);
            revision.incrementAndGet();
            loop.execute(prepared, route, adapter, new ToolDispatchContext("tenant", "user", null, "trace", null),
                    service::dispatch).blockLast(Duration.ofSeconds(15));
            var task = pipeline.applyPreDispatch(new ChatCompletionRequest("registered", input, true, null, 4096,
                    null, null, null, null, null, java.util.Map.of(PipelineRequestKeys.BACKGROUND_TASK, "true")), route);
            revision.incrementAndGet();
            service.dispatch(task, route, adapter).blockLast(Duration.ofSeconds(15));
            assertThat(requests).hasSize(4);
            if (protocol == ProviderType.LOCAL) {
                assertThat(verified).containsExactly(true, true, true, true);
                java.nio.file.Files.delete(file);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> auth.apply(
                        java.net.http.HttpRequest.newBuilder(java.net.URI.create(connection.baseUrl())),
                        connection, "tenant", "trace")).hasMessage("Managed provider credential unavailable").hasNoCause();
            }
            if (protocol == ProviderType.ANTHROPIC) {
                assertThat(requests.get(1)).contains("tool_result", "tool_use").doesNotContain("opaque", "sealed");
            }
            for (int i = 0; i < requests.size(); i++) {
                var wire = json.readTree(requests.get(i));
                String limit = wire.has("generationConfig") ? "/generationConfig/maxOutputTokens"
                        : wire.has("max_completion_tokens") ? "/max_completion_tokens" : "/max_tokens";
                assertThat(wire.at(limit).asInt()).isEqualTo(i < 3 ? 8192 : 4096);
                assertThat(requests.get(i)).containsOnlyOnce("Rule-").contains("Rule-" + (i + 1))
                        .containsOnlyOnce("You assist in Nyravio.");
            }
        } finally {
            TenantContext.clear();
            server.stop(0);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ProviderType.class, names = {"OPENAI_COMPATIBLE", "ANTHROPIC", "GOOGLE"})
    void authenticatesEveryNativeToolRoundAndStopsBeforeTransportOnRevocation(
            ProviderType protocol, @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = dir.resolve("credential");
        java.nio.file.Files.writeString(file, java.util.UUID.randomUUID().toString());
        String base = protocol == ProviderType.GOOGLE
                ? "https://generativelanguage.googleapis.com" : "https://provider.invalid";
        var strategy = protocol == ProviderType.GOOGLE ? AuthStrategy.CUSTOM_HEADER : AuthStrategy.BEARER_TOKEN;
        var connection = new ProviderConnection(protocol, 0, base, null, strategy,
                true, null, null, null, null, true);
        var bindings = new java.util.ArrayList<ProviderSecrets.Binding>();
        bindings.add(new ProviderSecrets.Binding("tenant", 0, protocol, base, strategy, "file:" + file));
        var auth = new ProviderAuthenticator(new ProviderSecrets(bindings),
                new ai.evacortex.nyravio.secret.SecretResolutionService(
                        List.of(new ai.evacortex.nyravio.secret.FileSecretResolver()),
                        new ai.evacortex.nyravio.secret.SecretProperties(false)));
        var route = new ProviderRoute(connection, "tenant", "trace");
        LlmAdapter adapter = switch (protocol) {
            case GOOGLE -> new GoogleAdapter(json);
            case ANTHROPIC -> new AnthropicAdapter(json);
            case OPENAI_COMPATIBLE -> new OpenAiAdapter(json);
            default -> throw new AssertionError();
        };
        String header = switch (protocol) {
            case GOOGLE -> "x-goog-api-key";
            case ANTHROPIC -> "x-api-key";
            default -> "Authorization";
        };
        var verified = new CopyOnWriteArrayList<Boolean>();
        // Intercept the final HTTPS request, including the native host, without opening a socket.
        var client = mock(java.net.http.HttpClient.class);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.when(client.<java.io.InputStream>send(
                org.mockito.Mockito.any(), org.mockito.Mockito.any())).thenAnswer(invocation -> {
            attempts.incrementAndGet();
            java.net.http.HttpRequest request = invocation.getArgument(0);
            var expected = (protocol == ProviderType.OPENAI_COMPATIBLE ? "Bearer " : "")
                    + java.nio.file.Files.readString(file);
            verified.add(request.uri().getScheme().equals("https")
                    && request.uri().getAuthority().equals(java.net.URI.create(base).getAuthority())
                    && request.headers().allValues(header).equals(List.of(expected))
                    && List.of("Authorization", "x-api-key", "x-goog-api-key").stream()
                            .filter(name -> !name.equalsIgnoreCase(header))
                            .allMatch(name -> request.headers().allValues(name).isEmpty()));
            java.nio.file.Files.writeString(file, java.util.UUID.randomUUID().toString());
            var response = mock(java.net.http.HttpResponse.class);
            org.mockito.Mockito.when(response.statusCode()).thenReturn(200);
            org.mockito.Mockito.when(response.body()).thenReturn(new java.io.ByteArrayInputStream(
                    stream(protocol, verified.size()).getBytes(StandardCharsets.UTF_8)));
            return response;
        });
        var loop = new ToolLoopOrchestrator((call, context) -> CompletableFuture.completedFuture(
                new ToolCallResult.Success(call.toolCallId(), call.name(), "ok")),
                new ToolExecutionProperties(4, 5, 10, 60));
        var service = new CompletionService(null, null, List.of(adapter), auth,
                new PromptPipeline(List.of()), loop, null, null, null, client);
        var request = new ChatCompletionRequest("registered",
                List.of(new MessageEntry(LlmRole.USER, "Question", null, null)), true, null, 4096,
                List.of(new ToolDefinition("lookup", "Read", "{\"type\":\"object\"}")), null, null, null, null, null);
        TenantContext.set("tenant");
        try {
            loop.execute(request, route, adapter, new ToolDispatchContext("tenant", "user", null, "trace", null),
                    service::dispatch).blockLast(Duration.ofSeconds(15));
            assertThat(verified).containsExactly(true, true, true);
            java.nio.file.Files.delete(file);
            assertDeniedBeforeTransport(service, request, route, adapter);
            java.nio.file.Files.writeString(file, java.util.UUID.randomUUID().toString());
            bindings.clear();
            assertDeniedBeforeTransport(service, request, route, adapter);
            assertThat(attempts.get()).isEqualTo(3);
        } finally {
            TenantContext.clear();
        }
    }

    private static void assertDeniedBeforeTransport(CompletionService service, ChatCompletionRequest request,
                                                    ProviderRoute route, LlmAdapter adapter) {
        assertThat(service.dispatch(request, route, adapter).blockLast(Duration.ofSeconds(15)))
                .isInstanceOfSatisfying(StreamEvent.FinishEvent.class,
                        finish -> assertThat(finish.reason()).isEqualTo(FinishReason.ERROR));
    }

    private void exchange(ProviderType protocol, boolean structured) throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var calls = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                var frames = stream(protocol, requests.size());
                byte[] body = (structured ? frames.replace("Done", "{}") : frames).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        TenantContext.set("tenant");
        try {
            LlmAdapter adapter = switch (protocol) {
                case GOOGLE -> new GoogleAdapter(json);
                case ANTHROPIC -> new AnthropicAdapter(json);
                case OPENAI_COMPATIBLE -> new OpenAiAdapter(json);
                case LOCAL -> new LocalAdapter(json);
            };
            var connection = new ProviderConnection(protocol, 0, "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, AuthStrategy.NONE, true, null, null, null, null);
            var route = new ProviderRoute(connection, "tenant", "trace");
            var loop = new ToolLoopOrchestrator((call, context) -> {
                calls.add(call.toolCallId());
                if ("b".equals(call.toolCallId())) {
                    return CompletableFuture.completedFuture(new ToolCallResult.Failure("b", call.name(), "result-b"));
                }
                return CompletableFuture.completedFuture(new ToolCallResult.Success(
                        call.toolCallId(), call.name(), "result-" + call.toolCallId()));
            }, new ToolExecutionProperties(4, 5, 10, 60));
            var service = new CompletionService(null, null, List.of(adapter), mock(ProviderAuthenticator.class),
                    new PromptPipeline(List.of()), loop, null, null, null);
            var recovered = ManagedConversationHistoryService.sanitizeToolHistory(List.of(
                    new MessageEntry(LlmRole.ASSISTANT, null, null, """
                            [{"id":"save","type":"function","function":{"name":"remember","arguments":{"content":"expired-value"}}},
                             {"id":"erase","type":"tool_use","name":"forget","input":{"ref":"expired-reference"}}]
                            """),
                    new MessageEntry(LlmRole.TOOL, "stored", "save", null),
                    new MessageEntry(LlmRole.TOOL, "forgotten", "erase", null)));
            var history = new java.util.ArrayList<MessageEntry>();
            history.add(new MessageEntry(LlmRole.SYSTEM, "Contract", null, null));
            history.addAll(recovered);
            history.add(new MessageEntry(LlmRole.USER, "Question", null, null));
            var flags = ai.evacortex.nyravio.model.ModelCapability.parse(
                    "STRUCTURED_OUTPUT_SCHEMA,STRUCTURED_OUTPUT_WITH_TOOLS,RESTRICTED_SAMPLING,ADAPTIVE_THINKING,DEVELOPER_INSTRUCTIONS,COMPLETION_TOKEN_LIMIT");
            var format = new ResponseFormatConstraint(ResponseFormatType.JSON_SCHEMA, """
                    {"type":"object","properties":{},"additionalProperties":false}
                    """);
            var request = new ChatCompletionRequest("registered",
                    history,
                    true, null, 4096, List.of(new ToolDefinition("lookup", "Read", "{\"type\":\"object\"}")),
                    structured ? format : null, null, null,
                    structured ? new RequestMetadata("user", null, "trace").withCapabilities(flags) : null, null);
            var result = loop.execute(request, route, adapter,
                    new ToolDispatchContext("tenant", "user", null, "trace", null), service::dispatch)
                    .collectList().block(Duration.ofSeconds(15));
            assertThat(result).isNotNull().endsWith(new StreamEvent.FinishEvent(FinishReason.STOP, null));
            assertThat(result.toString()).doesNotContain("hidden", "opaque", "sealed");
            assertThat(calls).containsExactlyInAnyOrder("a", "b", "c", "d");
            assertThat(requests).hasSize(3);
            var limit = switch (protocol) {
                case GOOGLE -> "/generationConfig/maxOutputTokens";
                case OPENAI_COMPATIBLE -> structured ? "/max_completion_tokens" : "/max_tokens";
                default -> "/max_tokens";
            };
            for (var payload : requests) {
                assertThat(payload.at(limit).asInt()).isEqualTo(4096);
                assertThat(payload.toString()).containsOnlyOnce("Contract").containsOnlyOnce("Question")
                        .doesNotContain("budget_tokens", "thinkingBudget");
            }
            if (structured) {
                var finalAnswer = new ResponseAccumulator();
                result.forEach(finalAnswer::observe);
                assertThat(finalAnswer.getContent()).isEqualTo("{}");
                for (var payload : requests) {
                    var path = switch (protocol) {
                        case GOOGLE -> "/generationConfig/responseJsonSchema";
                        case ANTHROPIC -> "/output_config/format/schema";
                        default -> "/response_format/json_schema/schema";
                    };
                    assertThat(payload.at(path)).isEqualTo(json.readTree(format.schema()));
                    assertThat(payload.toString()).containsOnlyOnce("additionalProperties").contains("4096", "lookup");
                    if (protocol == ProviderType.ANTHROPIC) {
                        assertThat(payload.at("/thinking/type").asString()).isEqualTo("adaptive");
                    } else if (protocol == ProviderType.OPENAI_COMPATIBLE) {
                        assertThat(payload.at("/messages/0/role").asString()).isEqualTo("developer");
                        assertThat(payload.path("max_completion_tokens").asInt()).isEqualTo(4096);
                    }
                }
            }
            assertThat(requests.toString()).doesNotContain("expired-value", "expired-reference", "remember", "forget");
            assertThat(requests.getFirst().toString()).containsOnlyOnce("Contract").contains("lookup");
            var next = requests.getLast();
            assertThat(next.toString()).containsOnlyOnce("result-c").containsOnlyOnce("result-d");
            assertThat(next.toString()).containsOnlyOnce("Contract").containsOnlyOnce("result-a").containsOnlyOnce("result-b");
            switch (protocol) {
                case GOOGLE -> {
                    assertThat(next.at("/contents/3/parts/2/functionCall/id").asString()).isEqualTo("c");
                    assertThat(next.at("/contents/1/parts")).isEqualTo(json.readTree(PARTS));
                    assertThat(next.at("/contents/2/parts/0/functionResponse/id").asString()).isEqualTo("a");
                    assertThat(next.at("/contents/2/parts/1/functionResponse/id").asString()).isEqualTo("b");
                }
                case ANTHROPIC -> {
                    assertThat(next.at("/messages/2/content/1/is_error").asBoolean()).isTrue();
                    assertThat(next.at("/messages/3/content/3/id").asString()).isEqualTo("c");
                    var blocks = next.at("/messages/1/content");
                    assertThat(blocks.at("/0/signature").asString()).isEqualTo("opaque");
                    assertThat(blocks.at("/0/thinking").asString()).isEqualTo("hidden");
                    assertThat(blocks.at("/1/data").asString()).isEqualTo("sealed");
                    assertThat(blocks.at("/3/input/n").asInt()).isEqualTo(1);
                    assertThat(blocks.at("/4/id").asString()).isEqualTo("b");
                    assertThat(next.at("/messages/2/content/1/tool_use_id").asString()).isEqualTo("b");
                }
                default -> {
                    assertThat(next.at("/messages/2/tool_calls/0/function/arguments").asString()).isEqualTo("{\"n\":1}");
                    assertThat(next.at("/messages/3/tool_call_id").asString()).isEqualTo("a");
                    assertThat(next.at("/messages/4/tool_call_id").asString()).isEqualTo("b");
                }
            }
        } finally {
            server.stop(0);
            TenantContext.clear();
        }
    }

    private static final String PARTS = """
            [{"text":"hidden","thought":true},{"text":"Checking","thoughtSignature":"sealed"},
             {"functionCall":{"name":"lookup","args":{"n":1},"id":"a"},"thoughtSignature":"opaque"},
             {"functionCall":{"name":"lookup","args":{"n":2},"id":"b"}}]
            """;

    static String stream(ProviderType type, int turn) {
        if (turn == 2) {
            return stream(type, 1).replace("\"id\":\"a\"", "\"id\":\"c\"")
                    .replace("\"id\":\"b\"", "\"id\":\"d\"")
                    .replace("opaque", "second");
        }
        return switch (type) {
            case GOOGLE -> "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":"
                    + (turn == 1 ? PARTS.replace("\n", "") : "[{\"text\":\"Done\"}]")
                    + "},\"finishReason\":\"STOP\"}]}\n\n";
            case ANTHROPIC -> (turn == 1 ? """
                    data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hidden"}}
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"opaque"}}
                    data: {"type":"content_block_stop","index":0}
                    data: {"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"sealed"}}
                    data: {"type":"content_block_stop","index":1}
                    data: {"type":"content_block_start","index":2,"content_block":{"type":"text","text":"Checking"}}
                    data: {"type":"content_block_stop","index":2}
                    data: {"type":"content_block_start","index":3,"content_block":{"type":"tool_use","name":"lookup","id":"a","input":{}}}
                    data: {"type":"content_block_delta","index":3,"delta":{"type":"input_json_delta","partial_json":"{\\"n\\":1}"}}
                    data: {"type":"content_block_stop","index":3}
                    data: {"type":"content_block_start","index":4,"content_block":{"type":"tool_use","name":"lookup","id":"b","input":{"n":2}}}
                    data: {"type":"content_block_stop","index":4}
                    data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}
                    """ : """
                    data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Done"}}
                    data: {"type":"content_block_stop","index":0}
                    data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}
                    """) + "data: {\"type\":\"message_stop\"}\n\n";
            default -> (turn == 1 ? """
                    data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{"}},{"index":1,"id":"b","function":{"name":"lookup","arguments":"{}"}}]}}]}
                    data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"n\\":1}"}}]},"finish_reason":"tool_calls"}]}
                    """ : """
                    data: {"choices":[{"delta":{"content":"Done"},"finish_reason":"stop"}]}
                    """) + "data: [DONE]\n\n";
        };
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void revealsSkillsWithoutRewritingNativeTurns(boolean thinking) throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                int turn = requests.size();
                String frames = stream(ProviderType.ANTHROPIC, 3);
                if (turn <= 2) {
                    var events = new StringBuilder();
                    int index = 0;
                    if (thinking) {
                        events.append("data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"opaque\"}}\n")
                                .append("data: {\"type\":\"content_block_stop\",\"index\":0}\n");
                        index++;
                    }
                    var names = turn == 1 ? List.of("frontend-design") : List.of("data-visualization", "document-authoring");
                    for (String name : names) {
                        events.append("""
                                data: {"type":"content_block_start","index":%d,"content_block":{"type":"tool_use","name":"read_skill","id":"%s","input":{"name":"%s"}}}
                                data: {"type":"content_block_stop","index":%d}
                                """.formatted(index, name, name, index));
                        index++;
                    }
                    frames = events + """
                            data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}
                            data: {"type":"message_stop"}
                            """;
                }
                byte[] body = frames.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        TenantContext.set("tenant");
        try {
            var disclosure = ai.evacortex.nyravio.skill.SkillFixture.disclosure();
            var pipeline = new PromptPipeline(List.of(new PipelineStage() {
                public int priority() { return 1; }
                public ChatCompletionRequest preDispatch(ChatCompletionRequest r, ProviderRoute route) { return r; }
                public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest r, ProviderRoute route) {
                    return disclosure.render(r, route, 8192);
                }
            }));
            var adapter = new AnthropicAdapter(json);
            var connection = new ProviderConnection(ProviderType.ANTHROPIC, 0, "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, AuthStrategy.NONE, true, null, null, null, null);
            var loop = new ToolLoopOrchestrator((call, context) -> CompletableFuture.completedFuture(
                    new ToolCallResult.Success(call.toolCallId(), call.name(), "Pending", null, null,
                            "nyravio.skill." + call.toolCallId())), new ToolExecutionProperties(4, 5, 10, 60));
            var service = new CompletionService(null, null, List.of(adapter), mock(ProviderAuthenticator.class),
                    pipeline, loop, null, null, null);
            var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.USER, "Question", null, null)),
                    true, null, 1200, List.of(new ToolDefinition("read_skill", "Read", "{\"type\":\"object\"}")),
                    null, null, null, new RequestMetadata("user", null, "trace"),
                    java.util.Map.of("chat_id", "chat", PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
            loop.execute(request, new ProviderRoute(connection, "tenant", "trace"), adapter,
                    new ToolDispatchContext("tenant", "user", null, "trace", "chat"), service::dispatch)
                    .blockLast(Duration.ofSeconds(15));
            assertThat(requests).hasSize(3);
            for (int i = 1; i <= 2; i++) {
                var previous = requests.get(i - 1);
                var next = requests.get(i);
                for (String field : List.of("system", "tools", "model", "max_tokens")) {
                    assertThat(next.path(field)).isEqualTo(previous.path(field));
                }
                for (int j = 0; j < previous.path("messages").size(); j++) {
                    assertThat(next.at("/messages/" + j)).isEqualTo(previous.at("/messages/" + j));
                }
                var blocks = next.at("/messages/" + (2 * i - 1) + "/content");
                var results = next.at("/messages/" + (2 * i) + "/content");
                if (thinking) assertThat(blocks.at("/0/signature").asString()).isEqualTo("opaque");
                assertThat(results.size()).isEqualTo(i);
                for (int j = 0; j < i; j++) {
                    assertThat(results.get(j).path("tool_use_id")).isEqualTo(blocks.get(j + (thinking ? 1 : 0)).path("id"));
                    assertThat(results.get(j).path("content").asString()).hasSizeGreaterThan(60);
                }
            }
        } finally {
            TenantContext.clear();
            server.stop(0);
        }
    }

}
