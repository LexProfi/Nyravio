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
import ai.evacortex.nyravio.toolserver.ExternalToolRegistry;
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
                        new tools.jackson.databind.ObjectMapper(),
                        null, ledger),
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
