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

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DefaultLlmRouterTest {

    private static final String TENANT = "test-tenant";
    private final DefaultLlmRouter router = new DefaultLlmRouter();

    @Test
    void resolvesByNamedConnection() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, true),
                connection(ProviderType.ANTHROPIC, 1, true));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(1, ProviderType.ANTHROPIC, false, true));

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().connection().providerType()).isEqualTo(ProviderType.ANTHROPIC);
        assertThat(route.get().connection().connectionIndex()).isEqualTo(1);
        assertThat(route.get().tenantId()).isEqualTo(TENANT);
    }

    @Test
    void namedConnectionNotFoundReturnsEmpty() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, true));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(5, ProviderType.GOOGLE, false, true));

        assertThat(router.resolve(request, catalogue, TENANT)).isEmpty();
    }

    @Test
    void namedConnectionDisabledReturnsEmpty() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.ANTHROPIC, 1, false));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(1, ProviderType.ANTHROPIC, false, true));

        assertThat(router.resolve(request, catalogue, TENANT)).isEmpty();
    }

    @Test
    void localFirstPrefersLocalConnection() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, true),
                connection(ProviderType.LOCAL, 1, true));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(null, null, true, true));

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().connection().providerType()).isEqualTo(ProviderType.LOCAL);
    }

    @Test
    void localFirstFallsBackWhenNoLocalAvailable() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, true));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(null, null, true, true));

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().connection().providerType())
                .isEqualTo(ProviderType.OPENAI_COMPATIBLE);
    }

    @Test
    void localFirstSkipsDisabledLocalAndFallsBack() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.LOCAL, 0, false),
                connection(ProviderType.OPENAI_COMPATIBLE, 1, true));

        ChatCompletionRequest request = requestWithHints(
                new RoutingHints(null, null, true, true));

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().connection().providerType())
                .isEqualTo(ProviderType.OPENAI_COMPATIBLE);
    }

    @Test
    void noHintsPicksFirstEnabledConnection() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, false),
                connection(ProviderType.ANTHROPIC, 1, true));

        ChatCompletionRequest request = requestWithHints(null);

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().connection().providerType()).isEqualTo(ProviderType.ANTHROPIC);
    }

    @Test
    void emptyCatalogueReturnsEmpty() {
        ChatCompletionRequest request = requestWithHints(null);

        assertThat(router.resolve(request, Collections.emptyList(), TENANT)).isEmpty();
        assertThat(router.resolve(request, null, TENANT)).isEmpty();
    }

    @Test
    void allDisabledReturnsEmpty() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, false),
                connection(ProviderType.ANTHROPIC, 1, false));

        ChatCompletionRequest request = requestWithHints(null);

        assertThat(router.resolve(request, catalogue, TENANT)).isEmpty();
    }

    @Test
    void correlationIdPropagated() {
        List<ProviderConnection> catalogue = List.of(
                connection(ProviderType.OPENAI_COMPATIBLE, 0, true));

        ChatCompletionRequest request = new ChatCompletionRequest(
                "gpt-4o", List.of(), true, null, null, null, null, null,
                null,
                new RequestMetadata("user-1", null, "corr-abc"),
                null);

        Optional<ProviderRoute> route = router.resolve(request, catalogue, TENANT);

        assertThat(route).isPresent();
        assertThat(route.get().correlationId()).isEqualTo("corr-abc");
    }

    @Test
    void providerConnectionToStringMasksCredential() {
        ProviderConnection conn = connection(ProviderType.OPENAI_COMPATIBLE, 0, true);
        String str = conn.toString();

        assertThat(str).contains("OPENAI_COMPATIBLE");
        assertThat(str).doesNotContain("sk-test");
        assertThat(str).contains("***");
    }

    private static ProviderConnection connection(ProviderType type, int index,
                                                  boolean enabled) {
        return new ProviderConnection(type, index,
                "https://api.example.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, enabled,
                null, null, null, null);
    }

    private static ChatCompletionRequest requestWithHints(RoutingHints hints) {
        return new ChatCompletionRequest(
                "gpt-4o", List.of(), true, null, null, null, null, null,
                hints, null, null);
    }
}
