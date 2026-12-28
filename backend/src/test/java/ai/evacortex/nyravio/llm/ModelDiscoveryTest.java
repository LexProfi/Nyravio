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


import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.secret.FileSecretResolver;
import ai.evacortex.nyravio.secret.SecretProperties;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.ObjectMapper;

class ModelDiscoveryTest {
    private final SsrfSafeTransport transport = mock(SsrfSafeTransport.class);
    private final List<HttpRequest> sent = new ArrayList<>();
    private int status = 200;
    private int psStatus = 200;

    @org.junit.jupiter.api.Test
    void preservesValidRowsAndOptionalDetailsWithoutAcceptingRevokedAccess() throws Exception {
        var service = fixture(mock(ProviderAuthenticator.class));
        var c = new ProviderConnection(ProviderType.LOCAL, 1, "http://localhost", null, AuthStrategy.NONE,
                true, null, null, null, null, false);
        body = """
                {"models":[{"name":"chat"},null,{"name":"../bad"},{"name":"compact"}]}
                """;
        var result = service.discover(c, "tenant", true, null, null, () -> true);
        assertEquals(List.of("chat", "compact"), result.items().stream().map(ModelDiscovery.Item::id).toList());
        assertTrue(result.partial());
        psStatus = 503;
        var details = service.discover(c, "tenant", true, "chat", null, () -> true);
        assertTrue(details.partial());
        assertEquals(32768, details.items().getFirst().reported());
        assertNull(details.items().getFirst().running());
        psStatus = 403;
        assertEquals("FORBIDDEN", service.discover(c, "tenant", true, "chat", null, () -> true).status());
        assertTrue(service.discover(c, "tenant", true, "chat", null, () -> false).items().isEmpty());
    }

    private String body = "{\"object\":\"list\",\"data\":[]}";

    @SuppressWarnings("unchecked")
    private ModelDiscovery fixture(ProviderAuthenticator auth) throws Exception {
        var validator = mock(OutboundEndpointValidator.class);
        when(validator.validate(anyString(), anyBoolean())).thenAnswer(i -> URI.create(i.getArgument(0)));
        when(transport.sendBoundedUntil(any(), anyLong(), eq(524288), anyBoolean(), any(), any())).thenAnswer(i -> {
            HttpRequest req = i.getArgument(0);
            sent.add(req);
            String payload = body;
            if (req.uri().getPath().equals("/api/show")) {
                assertEquals("POST", req.method());
                payload = """
                        {"model_info":{"general.architecture":"test","test.context_length":32768},
                         "capabilities":["completion"]}
                        """;
            } else {
                assertEquals("GET", req.method());
                assertTrue(req.bodyPublisher().isEmpty());
            }
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(req.uri().getPath().equals("/api/ps") ? psStatus : status);
            when(response.body()).thenReturn(payload);
            return response;
        });
        return new ModelDiscovery(auth, validator, transport, mock(ScheduledExecutorService.class), new ObjectMapper());
    }

    @ParameterizedTest
    @EnumSource(ProviderType.class)
    void checksNativeMetadataWithFreshScopedCredentials(ProviderType type, @TempDir Path dir) throws Exception {
        String base = switch (type) {
            case OPENAI_COMPATIBLE -> "https://api.openai.com/v1";
            case ANTHROPIC -> "https://api.anthropic.com";
            case GOOGLE -> "https://generativelanguage.googleapis.com";
            case LOCAL -> "http://localhost:11434";
        };
        String header = switch (type) {
            case ANTHROPIC -> "x-api-key";
            case GOOGLE -> "x-goog-api-key";
            default -> "Authorization";
        };
        body = switch (type) {
            case ANTHROPIC -> "{\"data\":[{\"type\":\"model\",\"id\":\"sample\"}],\"has_more\":false}";
            case GOOGLE -> "{\"models\":[{\"name\":\"models/sample\"}]}";
            default -> "{\"object\":\"list\",\"data\":[{\"id\":\"sample\",\"object\":\"model\"}]}";
        };
        var file = dir.resolve("mounted");
        var strategy = type == ProviderType.GOOGLE ? AuthStrategy.CUSTOM_HEADER : AuthStrategy.BEARER_TOKEN;
        var conn = new ProviderConnection(type, 2, base, null, strategy, true, null, null, null, null, true);
        var bindings = new ArrayList<ProviderSecrets.Binding>();
        bindings.add(new ProviderSecrets.Binding("tenant", 2, type, base, strategy, "file:" + file));
        var probe = fixture(new ProviderAuthenticator(new ProviderSecrets(bindings),
                new SecretResolutionService(List.of(new FileSecretResolver()), new SecretProperties(false))));
        TenantContext.set("tenant");
        try {
            assertEquals("CREDENTIAL", probe.discover(conn, "tenant", false, null, null, () -> true).status());
            assertTrue(sent.isEmpty());
            for (int i = 0; i < 2; i++) {
                String current = UUID.randomUUID().toString();
                Files.writeString(file, current);
                var result = probe.discover(conn, "tenant", false, null, null, () -> true);
                assertEquals("OK", result.status());
                assertEquals("sample", result.items().getFirst().id());
                assertFalse(result.toString().contains(current));
                var request = sent.get(i);
                assertEquals(type == ProviderType.GOOGLE ? "/v1beta/models" : "/v1/models", request.uri().getPath());
                assertTrue(request.headers().firstValue(header).orElseThrow()
                        .equals((header.equals("Authorization") ? "Bearer " : "") + current));
                if (type == ProviderType.ANTHROPIC) assertTrue(request.headers().firstValue("anthropic-version").isPresent());
            }
            body += " ".repeat(10000);
            assertEquals("OK", probe.discover(conn, "tenant", false, null, null, () -> true).status());
            body = "{}";
            assertEquals("INVALID", probe.discover(conn, "tenant", false, null, null, () -> true).status());
            assertEquals("RESTRICTED", probe.discover(conn, "tenant", false, "../x", null, () -> true).status());
            assertEquals("CHANGED", probe.discover(conn, "tenant", false, null, null, () -> false).status());
            assertEquals("CHANGED", probe.discover(conn, "tenant", false, null, null, () -> { bindings.clear(); return true; }).status());
            assertEquals("CREDENTIAL", probe.discover(conn, "tenant", false, null, null, () -> true).status());
            assertEquals(6, sent.size());
        } finally {
            TenantContext.clear();
        }
    }

    @org.junit.jupiter.api.Test
    void reportsLimitsSeparatelyAndOnlyFetchesSelectedMetadata() throws Exception {
        var service = fixture(mock(ProviderAuthenticator.class));
        var c = new ProviderConnection(ProviderType.LOCAL, 1, "http://localhost", null, AuthStrategy.NONE,
                true, List.of("chat"), null, null, null, false);
        body = """
                {"models":[{"name":"chat","context_length":4096},{"name":"other"}]}
                """;
        var page = service.discover(c, "tenant", true, null, null, () -> true);
        assertEquals(1, page.items().size());
        assertEquals(1, sent.size());
        var model = service.discover(c, "tenant", true, "chat", null, () -> true).items().getFirst();
        assertEquals(32768, model.reported());
        assertEquals(4096, model.running());
        assertEquals(List.of("/api/tags", "/api/show", "/api/ps"),
                sent.stream().map(r -> r.uri().getPath()).toList());
        assertEquals("RESTRICTED", service.discover(c, "tenant", true, "other", null, () -> true).status());
        assertEquals(3, sent.size());
    }

    @org.junit.jupiter.api.Test
    void followsOnlyRequestedPagesAndRejectsRepeatedCursor() throws Exception {
        var service = fixture(mock(ProviderAuthenticator.class));
        var c = new ProviderConnection(ProviderType.GOOGLE, 1, "https://example.org", null, AuthStrategy.NONE,
                true, null, null, null, null, false);
        body = """
                {"models":[{"name":"models/vector","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"a+b"}
                """;
        var page = service.discover(c, "tenant", false, null, null, () -> true);
        assertTrue(page.items().getFirst().embeddingOnly());
        assertEquals(1, sent.size());
        var next = service.discover(c, "tenant", false, null, page.cursor(), () -> true);
        assertTrue(next.partial());
        assertNull(next.cursor());
        assertTrue(sent.getLast().uri().getRawQuery().endsWith("pageToken=a%2Bb"));
        status = 403;
        assertEquals("FORBIDDEN", service.discover(c, "tenant", false, null, null, () -> true).status());
    }

    @org.junit.jupiter.api.Test
    void numericFieldsRejectCoercion() {
        var mapper = new ObjectMapper();
        for (var raw : List.of("0.5", "1e2", "2147483648.0", "true", "\"7abc\"", "\"\"")) {
            assertThrows(tools.jackson.core.JacksonException.class,
                    () -> mapper.readValue("{\"connectSeconds\":" + raw + "}", ConnectionTimeouts.class));
            assertThrows(tools.jackson.core.JacksonException.class,
                    () -> mapper.readValue("{\"contextWindow\":" + raw + "}",
                            ai.evacortex.nyravio.model.CreateModelRequest.class));
        }
    }
}
