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
package ai.evacortex.nyravio.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ExecutionControl;
import ai.evacortex.nyravio.llm.ExternalToolDispatchPort;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDefinition;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.llm.ToolExecutionLedger;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.ObjectMapper;

class DefaultToolDispatcherTest {

    private static final BuiltInToolRegistry EMPTY_REGISTRY =
            new BuiltInToolRegistry(List.of());

    private final ExternalToolDispatchPort toolPort =
            mock(ExternalToolDispatchPort.class);
    private final AuditService auditService =
            mock(AuditService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ToolExecutionLedger ledger = permissiveLedger();

    private final DefaultToolDispatcher dispatcher =
            new DefaultToolDispatcher(
                    EMPTY_REGISTRY, toolPort,
                    auditService, objectMapper, ledger);

    private final ToolDispatchContext context =
            new ToolDispatchContext(
                    "test-tenant", "user-1", null, "corr-1", null);

    DefaultToolDispatcherTest() {
        when(toolPort.resolveSharedClient(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(toolPort.evaluateSharedPolicy(any(), any(), any()))
                .thenReturn(ExternalToolDispatchPort.PolicyDecision.ALLOW);
    }

    @BeforeEach
    void setTenantContext() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void structuredKnowledgeResultConsumesByteBudgetAndPreservesFailureIdentity() {
        var handler = mock(BuiltInToolHandler.class);
        when(handler.toolName()).thenReturn("search_knowledge");
        when(handler.executionType()).thenReturn(ToolExecutionType.RESULT_BACK);
        var call = new AccumulatedToolCall(0, "knowledge-call", "search_knowledge", "{}");
        var control = new ExecutionControl(java.time.Instant.now().plusSeconds(60), 1, 256, 8);
        var requestContext = context.withExecutionControl(control);
        var hit = new ai.evacortex.nyravio.corpus.VectorSearchResult(
                "chunk", "file", "corpus", 0, "🧪".repeat(80), null);
        var evidence = ai.evacortex.nyravio.corpus.DocumentEvidence.tool("test-tenant", List.of(hit));
        when(handler.execute(call, requestContext)).thenReturn(CompletableFuture.completedFuture(
                new ToolCallResult.Success(call.toolCallId(), call.name(), "Ready", null, evidence)));
        var dispatch = new DefaultToolDispatcher(new BuiltInToolRegistry(List.of(handler)), toolPort,
                auditService, objectMapper, ledger);

        assertThat(dispatch.dispatch(call, requestContext).join())
                .isInstanceOfSatisfying(ToolCallResult.Failure.class, failure -> {
                    assertThat(failure.toolCallId()).isEqualTo("knowledge-call");
                    assertThat(failure.toolName()).isEqualTo("search_knowledge");
                    assertThat(failure.errorMessage()).contains("result byte budget exhausted");
                    assertThat(failure.documentEvidenceBudgetExceeded()).isTrue();
                });
    }

    @Test
    void builtInToolReturnsFailure() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "get_weather", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future).isCompleted();
        ToolCallResult result = future.join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void builtInFailureContainsToolName() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "get_weather", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("get_weather");
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not available");
    }

    @Test
    void externalToolReturnsFailure() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future).isCompleted();
        ToolCallResult result = future.join();
        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void externalFailureContainsServerPrefix() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("myserver");
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not available");
    }

    @Test
    void resultPreservesToolCallId() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "call_42", "some_tool", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_42");
    }

    @Test
    void resultPreservesToolName() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result.toolName())
                .isEqualTo("myserver::search");
    }

    @Test
    void dispatchReturnsCompletedFuture() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "fn", "{}");

        CompletableFuture<ToolCallResult> future =
                dispatcher.dispatch(call, context);

        assertThat(future.isDone()).isTrue();
        assertThat(future.isCompletedExceptionally()).isFalse();
    }

    @Test
    void multiSeparatorExternalTool() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "org::server::tool", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("org::server");
    }

    @Test
    void registeredHandlerDelegates() {
        BuiltInToolHandler handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "remember";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("remember", "desc", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.SIDE_EFFECT;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "handled"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(
                registry, toolPort,
                auditService, objectMapper, ledger);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "remember", "{\"fact\":\"test\"}");

        ToolCallResult result =
                disp.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.SideEffectAck.class);
        assertThat(result.toolCallId()).isEqualTo("c1");
        assertThat(result.toolName()).isEqualTo("remember");
    }

    @Test
    void registeredHandlerReceivesCorrectContext() {
        var capturedContext = new ToolDispatchContext[1];

        BuiltInToolHandler handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "test_tool";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("test_tool", "d", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.RESULT_BACK;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                capturedContext[0] = ctx;
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "ok"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(
                registry, toolPort,
                auditService, objectMapper, ledger);
        var call = new AccumulatedToolCall(
                0, "c1", "test_tool", "{}");

        disp.dispatch(call, context).join();

        assertThat(capturedContext[0]).isSameAs(context);
    }

    @Test
    void unregisteredBuiltInStillFails() {
        var handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "remember";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("remember", "d", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.SIDE_EFFECT;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "ok"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(
                registry, toolPort,
                auditService, objectMapper, ledger);
        var call = new AccumulatedToolCall(
                0, "c1", "unknown_tool", "{}");

        ToolCallResult result =
                disp.dispatch(call, context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("unknown_tool")
                .contains("not available");
    }

    @Test
    void externalToolDispatchedViaMcpSuccess() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        RichToolOutput richResult = new RichToolOutput(
                List.of(new RichToolContent("text", "search result")),
                false);
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        richResult));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("search result");
    }

    @Test
    void externalToolReturnsError() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        RichToolOutput richResult = new RichToolOutput(
                List.of(new RichToolContent(
                        "text", "something went wrong")),
                true);
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        richResult));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .isEqualTo("External tool returned an error");
    }

    @Test
    void externalMcpErrorWithoutContentDoesNotEvictConnection() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(null, true)));

        ToolCallResult result = dispatcher.dispatch(new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}"), context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .isEqualTo("External tool returned an error");
        verify(toolPort, never()).evictSharedClient(
                eq("test-tenant"), eq("myserver"));
    }

    @Test
    void personalMcpErrorDoesNotLeakDiagnosticContent() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        String qualifiedName = "personal::MyServer::search";
        when(toolPort.isPersonalTool(qualifiedName))
                .thenReturn(true);
        when(toolPort.extractPersonalServerName("personal::MyServer"))
                .thenReturn("MyServer");
        when(toolPort.personalFingerprint(
                eq("test-tenant"), eq("user-1"), eq("MyServer")))
                .thenReturn(Optional.of("fp-1"));
        when(toolPort.evaluateTrust(
                "test-tenant", "user-1", null, qualifiedName, "fp-1"))
                .thenReturn(ExternalToolDispatchPort.TrustDecision.ALWAYS);
        when(toolPort.resolvePersonalClient(
                eq("test-tenant"), eq("user-1"), eq("MyServer")))
                .thenReturn(Optional.of(toolClient));
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(
                                List.of(new RichToolContent(
                                        "text", "token=VERY_SECRET")), true)));

        ToolCallResult result = dispatcher.dispatch(new AccumulatedToolCall(
                0, "c1", qualifiedName, "{}"), context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .isEqualTo("Personal tool returned an error")
                .doesNotContain("VERY_SECRET");
        verify(toolPort, never()).evictPersonalClient(
                eq("test-tenant"), eq("user-1"), eq("MyServer"));
    }

    @Test
    void externalMcpResultIsBoundedBeforeModelContinuation() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(
                                List.of(new RichToolContent(
                                        "text", "Z".repeat(
                                                McpToolOutputLimiter.MAX_RESULT_CHARS + 10))),
                                false)));
        ToolCallResult result = dispatcher.dispatch(
                new AccumulatedToolCall(0, "c1", "myserver::search", "{}"),
                context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("Z".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS
                        - McpToolOutputLimiter.TRUNCATION_NOTICE.length())
                        + McpToolOutputLimiter.TRUNCATION_NOTICE);
    }

    @Test
    void personalMcpResultIsBoundedBeforeModelContinuation() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        String qualifiedName = "personal::MyServer::search";
        when(toolPort.isPersonalTool(qualifiedName))
                .thenReturn(true);
        when(toolPort.extractPersonalServerName("personal::MyServer"))
                .thenReturn("MyServer");
        when(toolPort.personalFingerprint(
                eq("test-tenant"), eq("user-1"), eq("MyServer")))
                .thenReturn(Optional.of("fp-1"));
        when(toolPort.evaluateTrust(
                "test-tenant", "user-1", null, qualifiedName, "fp-1"))
                .thenReturn(ExternalToolDispatchPort.TrustDecision.ALWAYS);
        when(toolPort.resolvePersonalClient(
                eq("test-tenant"), eq("user-1"), eq("MyServer")))
                .thenReturn(Optional.of(toolClient));
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        new RichToolOutput(
                                List.of(new RichToolContent(
                                        "text", "Q".repeat(
                                                McpToolOutputLimiter.MAX_RESULT_CHARS + 10))),
                                false)));
        ToolCallResult result = dispatcher.dispatch(
                new AccumulatedToolCall(0, "c1", qualifiedName, "{}"),
                context).join();

        assertThat(result).isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("Q".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS
                        - McpToolOutputLimiter.TRUNCATION_NOTICE.length())
                        + McpToolOutputLimiter.TRUNCATION_NOTICE);
    }

    @Test
    void externalToolServerNotFoundReturnsFail() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "absent::query", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("not available");
    }

    @Test
    void externalToolTransportFailureReturnsUnknown() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.failedFuture(
                        new RuntimeException("connection refused")));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .startsWith("UNKNOWN:")
                .doesNotContain("connection refused");
    }

    @Test
    void externalToolConnectionFailureEvictsCache() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.failedFuture(
                        new RuntimeException("connection refused")));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        dispatcher.dispatch(call, context).join();

        verify(toolPort).evictSharedClient(
                eq("test-tenant"), eq("myserver"));
    }

    @Test
    void externalToolAuditLogged() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        RichToolOutput richResult = new RichToolOutput(
                List.of(new RichToolContent("text", "ok")),
                false);
        when(toolClient.callTool(eq("search"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        richResult));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "{}");

        dispatcher.dispatch(call, context).join();

        verify(auditService, org.mockito.Mockito.atLeastOnce()).record(any());
    }

    @Test
    void externalToolPreservesCallId() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("srv")))
                .thenReturn(Optional.of(toolClient));

        RichToolOutput richResult = new RichToolOutput(
                List.of(new RichToolContent("text", "data")),
                false);
        when(toolClient.callTool(eq("fn"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        richResult));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "call_ext_99", "srv::fn", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result.toolCallId()).isEqualTo("call_ext_99");
    }

    @Test
    void externalToolMalformedArgumentsHandled() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::search", "not-json");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Failure.class);
        assertThat(((ToolCallResult.Failure) result).errorMessage())
                .contains("Invalid tool arguments");
    }

    @Test
    void builtInStillWorksWithMcpDeps() {
        BuiltInToolHandler handler = new BuiltInToolHandler() {
            @Override
            public String toolName() {
                return "ping";
            }

            @Override
            public ToolDefinition toolDefinition() {
                return new ToolDefinition("ping", "desc", "{}");
            }

            @Override
            public ToolExecutionType executionType() {
                return ToolExecutionType.RESULT_BACK;
            }

            @Override
            public CompletableFuture<ToolCallResult> execute(
                    AccumulatedToolCall call,
                    ToolDispatchContext ctx) {
                return CompletableFuture.completedFuture(
                        new ToolCallResult.Success(
                                call.toolCallId(), call.name(),
                                "pong"));
            }
        };

        var registry = new BuiltInToolRegistry(List.of(handler));
        var disp = new DefaultToolDispatcher(
                registry, toolPort,
                auditService, objectMapper, ledger);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "ping", "{}");

        ToolCallResult result =
                disp.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("pong");
    }

    @Test
    void externalToolContentConcatenated() {
        ExternalToolDispatchPort.ToolClient toolClient =
                mock(ExternalToolDispatchPort.ToolClient.class);
        when(toolPort.resolveSharedClient(
                eq("test-tenant"), eq("user-1"), eq("myserver")))
                .thenReturn(Optional.of(toolClient));

        RichToolOutput richResult = new RichToolOutput(
                List.of(
                        new RichToolContent("text", "line one"),
                        new RichToolContent("text", "line two"),
                        new RichToolContent("text", "line three")),
                false);
        when(toolClient.callTool(eq("multi"), any()))
                .thenReturn(CompletableFuture.completedFuture(
                        richResult));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "myserver::multi", "{}");

        ToolCallResult result =
                dispatcher.dispatch(call, context).join();

        assertThat(result)
                .isInstanceOf(ToolCallResult.Success.class);
        assertThat(((ToolCallResult.Success) result).content())
                .isEqualTo("line one\nline two\nline three");
    }

    @Test
    void externalToolNoAuditOnServerNotFound() {
        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "c1", "missing::tool", "{}");

        dispatcher.dispatch(call, context).join();

        verify(auditService, never()).record(any());
    }

    private static ToolExecutionLedger permissiveLedger() {
        var mock = Mockito.mock(ToolExecutionLedger.class);
        when(mock.reserve(any(), any())).thenReturn(
                new ToolExecutionLedger.Reservation(
                        "test-reservation", true,
                        ToolExecutionLedger.State.RESERVED));
        when(mock.markStarted(any(), any(), any())).thenReturn(true);
        when(mock.markSucceeded(any(), any(), any())).thenReturn(true);
        return mock;
    }
}
