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

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class CompletionServiceTest {

    @Autowired
    private ProviderCatalogueService catalogueService;

    @Autowired
    private LlmRouter router;

    @Autowired
    private AdminConfigRepository adminConfigRepository;

    @BeforeEach
    void setUp() {
        TenantContext.set("test-tenant");
    }

    @AfterEach
    void tearDown() {
        adminConfigRepository.deleteAll();
        TenantContext.clear();
    }

    @Test
    void completeThrowsWhenNoCatalogueConfigured() {
        CompletionService service = new CompletionService(
                catalogueService, router, List.of());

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
                catalogueService, router, List.of());

        assertThatThrownBy(() -> service.complete(minimalRequest()))
                .isInstanceOf(NoAdapterConfiguredException.class)
                .hasMessageContaining("OPENAI_COMPATIBLE");
    }

    @Test
    void completeResolvesRouteAndFindsAdapter() {
        catalogueService.saveCatalogue(List.of(
                new ProviderConnection(
                        ProviderType.LOCAL, 0,
                        "http://localhost:11434", null,
                        AuthStrategy.NONE, true,
                        null, null, null, null)), "admin");

        StubLlmAdapter stub = new StubLlmAdapter();
        CompletionService service = new CompletionService(
                catalogueService, router, List.of(stub));

        assertThatThrownBy(() -> service.complete(minimalRequest()))
                .isInstanceOf(ProviderUnavailableException.class)
                .hasMessageContaining("dispatch not yet implemented");
    }

    @Test
    void completeThrowsWithoutTenantContext() {
        TenantContext.clear();

        CompletionService service = new CompletionService(
                catalogueService, router, List.of());

        assertThatThrownBy(() -> service.complete(minimalRequest()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void completionServiceInitializesWithEmptyAdapterList() {
        CompletionService service = new CompletionService(
                catalogueService, router, List.of());
        assertThat(service).isNotNull();
    }

    @Test
    void completionServiceInitializesWithNullAdapterList() {
        CompletionService service = new CompletionService(
                catalogueService, router, null);
        assertThat(service).isNotNull();
    }

    private static ChatCompletionRequest minimalRequest() {
        return new ChatCompletionRequest(
                "gpt-4o",
                List.of(new MessageEntry(LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null, null, null, null);
    }
}
