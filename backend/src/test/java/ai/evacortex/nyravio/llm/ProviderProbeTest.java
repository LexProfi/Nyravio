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

import static ai.evacortex.nyravio.llm.ConnectionTestResponse.State.*;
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

class ProviderProbeTest {
    private final SsrfSafeTransport transport = mock(SsrfSafeTransport.class);
    private final List<HttpRequest> sent = new ArrayList<>();
    private int status = 200;
    private String body = "{\"object\":\"list\",\"data\":[]}";

    @SuppressWarnings("unchecked")
    private ProviderProbe fixture(ProviderAuthenticator auth) throws Exception {
        var validator = mock(OutboundEndpointValidator.class);
        when(validator.validate(anyString(), anyBoolean())).thenAnswer(i -> URI.create(i.getArgument(0)));
        when(transport.sendBoundedUntil(any(), anyLong(), eq(8192), anyBoolean(), any(), any())).thenAnswer(i -> {
            HttpRequest req = i.getArgument(0);
            sent.add(req);
            assertEquals("GET", req.method());
            assertTrue(req.bodyPublisher().isEmpty());
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(status);
            when(response.body()).thenReturn(body);
            return response;
        });
        return new ProviderProbe(auth, validator, transport, mock(ScheduledExecutorService.class), new ObjectMapper());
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
            assertFalse(probe.check(conn, "tenant", null, () -> true).success());
            assertTrue(sent.isEmpty());
            for (int i = 0; i < 2; i++) {
                String current = UUID.randomUUID().toString();
                Files.writeString(file, current);
                var result = probe.check(conn, "tenant", null, () -> true);
                assertEquals(type != ProviderType.LOCAL, result.success());
                assertEquals(VERIFIED, result.protocol());
                assertEquals(UNKNOWN, result.generation());
                assertEquals(NOT_APPLICABLE, result.model());
                assertFalse(result.toString().contains(current));
                var request = sent.get(i);
                assertEquals(type == ProviderType.GOOGLE ? "/v1beta/models" : "/v1/models", request.uri().getPath());
                assertTrue(request.headers().firstValue(header).orElseThrow()
                        .equals((header.equals("Authorization") ? "Bearer " : "") + current));
                if (type == ProviderType.ANTHROPIC) assertTrue(request.headers().firstValue("anthropic-version").isPresent());
            }
            assertEquals("CHANGED", probe.check(conn, "tenant", null, () -> false).reason());
            assertEquals("CHANGED", probe.check(conn, "tenant", null, () -> { bindings.clear(); return true; }).reason());
            assertFalse(probe.check(conn, "tenant", null, () -> true).success());
            assertEquals(4, sent.size());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void missingCredentialsAndUnreachableEndpointsCannotPass() throws Exception {
        var probe = fixture(new ProviderAuthenticator());
        var missing = new ProviderConnection(ProviderType.OPENAI_COMPATIBLE, 0, "https://api.openai.com",
                null, AuthStrategy.BEARER_TOKEN, true, null, null, null, null);
        assertEquals("CREDENTIAL_UNAVAILABLE", probe.check(missing, "tenant", null, () -> true).reason());
        assertTrue(sent.isEmpty());

        var gateway = new ProviderConnection(ProviderType.OPENAI_COMPATIBLE, 1, "https://gateway.example",
                UUID.randomUUID().toString(), AuthStrategy.BEARER_TOKEN, true, null, null, null, null);
        var publicMetadata = probe.check(gateway, "tenant", null, () -> true);
        assertEquals(VERIFIED, publicMetadata.protocol());
        assertEquals(UNKNOWN, publicMetadata.authentication());
        assertFalse(publicMetadata.success());
        doThrow(new java.net.ConnectException()).when(transport)
                .sendBoundedUntil(any(), anyLong(), anyInt(), anyBoolean(), any(), any());
        var unavailable = probe.check(gateway, "tenant", null, () -> true);
        assertEquals(FAILED, unavailable.reachability());
        assertEquals(UNKNOWN, unavailable.authentication());
        assertFalse(unavailable.success());
    }

    @Test
    void distinguishesModelEvidenceAndPermissionFromGeneration() throws Exception {
        var probe = fixture(new ProviderAuthenticator());
        var conn = new ProviderConnection(ProviderType.LOCAL, 0, "http://localhost:11434", null, AuthStrategy.NONE,
                true, List.of("sample"), null, null, null);
        assertEquals(FAILED, probe.check(conn, "tenant", "other", () -> true).model());
        assertTrue(sent.isEmpty());
        var list = probe.check(conn, "tenant", null, () -> true);
        assertTrue(list.success());
        assertEquals(NOT_APPLICABLE, list.authentication());
        body = "{\"id\":\"sample\",\"object\":\"model\"}";
        var found = probe.check(conn, "tenant", "sample", () -> true);
        assertEquals(VERIFIED, found.model());
        assertEquals("/v1/models/sample", sent.getLast().uri().getPath());
        assertEquals(FAILED, probe.check(conn, "tenant", null, () -> true).protocol());
        status = 404;
        assertEquals(UNKNOWN, probe.check(conn, "tenant", "sample", () -> true).model());
        body = "{\"error\":{\"code\":\"model_not_found\"}}";
        assertEquals(FAILED, probe.check(conn, "tenant", "sample", () -> true).model());
        status = 403;
        var denied = probe.check(conn, "tenant", null, () -> true);
        assertEquals(FAILED, denied.permission());
        assertNotEquals(FAILED, denied.authentication());
        status = 401;
        assertEquals(FAILED, probe.check(conn, "tenant", null, () -> true).authentication());
        doThrow(new java.net.SocketTimeoutException()).when(transport)
                .sendBoundedUntil(any(), anyLong(), anyInt(), anyBoolean(), any(), any());
        assertEquals("TIMEOUT", probe.check(conn, "tenant", null, () -> true).reason());
    }

    @Test
    void restrictingNewLiteralsPreservesExistingKeysOnlyWithinTheirRegistration() {
        var service = mock(ProviderCatalogueService.class);
        var editor = new ProviderCatalogueEditor(service, null,
                mock(ai.evacortex.nyravio.common.AdvisoryLockService.class), null, false);
        var type = ProviderType.OPENAI_COMPATIBLE;
        var bearer = AuthStrategy.BEARER_TOKEN;
        var old = new ProviderConnection(type, 0, "https://example.invalid", UUID.randomUUID().toString(),
                bearer, true, null, null, null, null);
        when(service.getCatalogue()).thenReturn(List.of(old));
        TenantContext.set("tenant");
        try {
            var edit = new ProviderConnectionRequest(type, old.baseUrl(), null, bearer, false,
                    null, null, null, null);
            assertTrue(old.credential().equals(editor.update(0, edit, "admin").orElseThrow().credential()));
            var replacement = new ProviderConnectionRequest(type, old.baseUrl(), UUID.randomUUID().toString(),
                    bearer, true, null, null, null, null);
            assertThrows(IllegalArgumentException.class, () -> editor.update(0, replacement, "admin"));
            var moved = new ProviderConnectionRequest(type, "https://other.invalid", null,
                    bearer, true, null, null, null, null);
            assertThrows(IllegalArgumentException.class, () -> editor.update(0, moved, "admin"));
            verify(service, times(1)).saveCatalogue(anyList(), anyString());
        } finally {
            TenantContext.clear();
        }
    }
}
