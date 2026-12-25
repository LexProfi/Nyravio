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

    @ParameterizedTest
    @EnumSource(ProviderType.class)
    void parallelToolsRoundTripOverHttp(ProviderType protocol) throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var calls = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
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
            var request = new ChatCompletionRequest("registered",
                    history,
                    true, null, 4096, List.of(new ToolDefinition("lookup", "Read", "{\"type\":\"object\"}")),
                    null, null, null, null, null);
            var result = loop.execute(request, route, adapter,
                    new ToolDispatchContext("tenant", "user", null, "trace", null), service::dispatch)
                    .collectList().block(Duration.ofSeconds(15));
            assertThat(result).isNotNull().endsWith(new StreamEvent.FinishEvent(FinishReason.STOP, null));
            assertThat(result.toString()).doesNotContain("hidden", "opaque", "sealed");
            assertThat(calls).containsExactlyInAnyOrder("a", "b", "c", "d");
            assertThat(requests).hasSize(3);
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

    private static String stream(ProviderType type, int turn) {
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
}
