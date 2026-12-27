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
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.context.*;
import ai.evacortex.nyravio.identity.*;
import ai.evacortex.nyravio.memory.*;
import ai.evacortex.nyravio.tenant.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

class MemoryDispatchPostgresTest extends PostgresIntegrationTestBase {
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ThreadRepository threads;
    @Autowired AdminConfigRepository settings;
    @Autowired PersonalMemoryService memory;
    @Autowired ContextAssembler assembler;
    @Autowired MemoryFactRevalidationStage revalidation;
    @Autowired ObjectMapper mapper;

    @ParameterizedTest
    @EnumSource(ProviderType.class)
    void configurationChangeRevokesAssembledFactsBeforeToolContinuation(ProviderType type) throws Exception {
        String tenant = UUID.randomUUID().toString();
        String marker = "VioletHarbor-" + tenant;
        var bodies = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] data = ProviderExchangeTest.stream(type, bodies.size()).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        TenantContext.set(tenant);
        try {
            tenants.save(new Tenant(tenant, "Dispatch"));
            var user = users.save(new User(tenant, "owner@example.test", "Owner", "unused", Role.USER)).getId();
            var chat = threads.save(new ChatThread(tenant, user, "Tests", null, null, null)).getId();
            assertThat(memory.storeFact(new StoreFactCommand.UserDirect(
                    tenant, user, marker, "preference", null, null, "format", true)))
                    .isInstanceOf(MemoryOperationResult.Stored.class);
            LlmAdapter adapter = switch (type) {
                case GOOGLE -> new GoogleAdapter(mapper);
                case ANTHROPIC -> new AnthropicAdapter(mapper);
                case OPENAI_COMPATIBLE -> new OpenAiAdapter(mapper);
                case LOCAL -> new LocalAdapter(mapper);
            };
            var connection = new ProviderConnection(type, 0, "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, AuthStrategy.NONE, true, null, null, null, null);
            var route = new ProviderRoute(connection, tenant, "trace");
            var request = new ChatCompletionRequest("registered",
                    List.of(new MessageEntry(LlmRole.USER, "Question", null, null)),
                    true, null, 4096, List.of(new ToolDefinition("lookup", "Read", "{\"type\":\"object\"}")),
                    null, null, null, new RequestMetadata(user, null, "trace"), Map.of("chat_id", chat));
            var options = mock(ContextEngineProperties.class);
            var stage = new ContextEnginePipelineStage(options, assembler);
            assertThat(adapter.translateRequest(stage.preDispatch(request, route), null).toString())
                    .doesNotContain(marker);
            when(options.enabled()).thenReturn(true);
            var prepared = stage.preDispatch(request, route);
            var loop = new ToolLoopOrchestrator((call, context) -> {
                if ("a".equals(call.toolCallId())) {
                    var entry = new AdminConfigEntry(tenant, "personal-memory");
                    entry.setConfigValue("{\"autoInjectionEnabled\":null}");
                    entry.setUpdatedAt(Instant.now());
                    settings.save(entry);
                }
                return CompletableFuture.completedFuture(new ToolCallResult.Success(
                        call.toolCallId(), call.name(), "result-" + call.toolCallId()));
            }, new ToolExecutionProperties(4, 5, 10, 60));
            var service = new CompletionService(null, null, List.of(adapter), mock(ProviderAuthenticator.class),
                    new PromptPipeline(List.of(revalidation)), loop, null, null, null);
            var result = loop.execute(prepared, route, adapter,
                    new ToolDispatchContext(tenant, user, null, "trace", chat), service::dispatch)
                    .collectList().block(Duration.ofSeconds(15));
            assertThat(result).endsWith(new StreamEvent.FinishEvent(FinishReason.STOP, null));
            assertThat(bodies).hasSize(3);
            assertThat(bodies.getFirst()).containsOnlyOnce(marker);
            assertThat(bodies.subList(1, 3)).allSatisfy(body ->
                    assertThat(body).contains("result-a").doesNotContain(marker));
            assertThat(adapter.translateRequest(stage.preDispatch(request, route), null).toString())
                    .doesNotContain(marker);
        } finally {
            TenantContext.clear();
            server.stop(0);
        }
    }
}
