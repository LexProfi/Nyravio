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
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.llm.AuthStrategy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class McpClientCacheTest {

    private McpClientCache cache;
    private ToolServerProperties properties;

    private ScheduledExecutorService testScheduler;

    @BeforeEach
    void setUp() {
        properties = new ToolServerProperties(50, 15, 30, 10, 5);
        testScheduler = Executors.newSingleThreadScheduledExecutor();
        cache = new McpClientCache(Runnable::run, testScheduler,
                properties, new ObjectMapper());
    }

    private ToolServerConnection connection(
            String id, String name, String endpoint,
            ToolServerAuth auth) {
        return new ToolServerConnection(
                id, name, ToolServerProtocol.STRUCTURED,
                endpoint, auth, true, null,
                null, null, null, null, null, null, null);
    }

    @Test
    void getOrCreateCachesClient() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1",
                "http://localhost:8080/mcp",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        McpClient first = cache.getOrCreate("tenant-1", conn);
        McpClient second = cache.getOrCreate("tenant-1", conn);

        assertThat(first).isSameAs(second);
    }

    @Test
    void getOrCreateDifferentTenantsIsolated() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1",
                "http://localhost:8080/mcp",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        McpClient clientA = cache.getOrCreate("tenant-a", conn);
        McpClient clientB = cache.getOrCreate("tenant-b", conn);

        assertThat(clientA).isNotSameAs(clientB);
    }

    @Test
    void getOrCreateDifferentEndpointsIsolated() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "tok", null);
        ToolServerConnection conn1 = connection(
                "srv-1", "S1", "http://host-a:8080/mcp", auth);
        ToolServerConnection conn2 = connection(
                "srv-2", "S2", "http://host-b:9090/mcp", auth);

        McpClient client1 = cache.getOrCreate("tenant-1", conn1);
        McpClient client2 = cache.getOrCreate("tenant-1", conn2);

        assertThat(client1).isNotSameAs(client2);
    }

    @Test
    void getOrCreateDifferentCredentialsIsolated() {
        ToolServerConnection conn1 = connection(
                "srv-1", "S1", "http://localhost:8080",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "token-a", null));
        ToolServerConnection conn2 = connection(
                "srv-1", "S1", "http://localhost:8080",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "token-b", null));

        McpClient client1 = cache.getOrCreate("tenant-1", conn1);
        McpClient client2 = cache.getOrCreate("tenant-1", conn2);

        assertThat(client1).isNotSameAs(client2);
    }

    @Test
    void differentConnectionsWithSameEndpointAndCredentialsAreIsolated() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "shared-token", null);
        ToolServerConnection first = connection(
                "connection-a", "First", "http://localhost:8080/mcp", auth);
        ToolServerConnection second = connection(
                "connection-b", "Second", "http://localhost:8080/mcp", auth);

        assertThat(cache.getOrCreate("tenant-1", first))
                .isNotSameAs(cache.getOrCreate("tenant-1", second));
    }

    @Test
    void personalClientsWithIdenticalConnectionIdsCannotShareSessions() {
        ToolServerConnection connection = connection(
                "same-connection", "SharedDisplayName",
                "http://localhost:8080/mcp",
                new ToolServerAuth(AuthStrategy.BEARER_TOKEN, "same-secret", null));

        McpClient alice = cache.getOrCreatePersonal("tenant-1", "alice", connection);
        McpClient bob = cache.getOrCreatePersonal("tenant-1", "bob", connection);

        assertThat(alice).isNotSameAs(bob);
        assertThat(cache.getOrCreatePersonal("tenant-1", "alice", connection))
                .isSameAs(alice);

        cache.evictPersonal("tenant-1", "alice", "same-connection");
        assertThat(cache.getOrCreatePersonal("tenant-1", "alice", connection))
                .isNotSameAs(alice);
        assertThat(cache.getOrCreatePersonal("tenant-1", "bob", connection))
                .isSameAs(bob);
    }

    @Test
    void evictRemovesClient() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1",
                "http://localhost:8080/mcp",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        McpClient before = cache.getOrCreate("tenant-1", conn);
        cache.evict("tenant-1", conn);
        McpClient after = cache.getOrCreate("tenant-1", conn);

        assertThat(before).isNotSameAs(after);
    }

    @Test
    void evictAllRemovesTenantEntries() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "tok", null);
        ToolServerConnection conn1 = connection(
                "1", "A", "http://a", auth);
        ToolServerConnection conn2 = connection(
                "2", "B", "http://b", auth);
        ToolServerConnection conn3 = connection(
                "3", "C", "http://c", auth);

        cache.getOrCreate("tenant-x", conn1);
        cache.getOrCreate("tenant-x", conn2);
        cache.getOrCreate("tenant-y", conn3);

        assertThat(cache.size()).isEqualTo(3);

        cache.evictAll("tenant-x");

        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void evictNonexistentNoOp() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1",
                "http://localhost/mcp",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        assertThatCode(() -> cache.evict("no-tenant", conn))
                .doesNotThrowAnyException();
    }

    @Test
    void credentialHashDeterministic() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "secret123", null);

        String hash1 = McpClientCache.hashCredential(auth);
        String hash2 = McpClientCache.hashCredential(auth);

        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).isNotBlank();
    }

    @Test
    void nullCredentialHandled() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.NONE, null, null);

        String hash = McpClientCache.hashCredential(auth);

        assertThat(hash).isEqualTo("none");
    }

    @Test
    void sizeReturnsCorrectCount() {
        assertThat(cache.size()).isZero();

        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "tok", null);
        cache.getOrCreate("t1",
                connection("1", "A", "http://a", auth));
        cache.getOrCreate("t2",
                connection("2", "B", "http://b", auth));

        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void normalizeEndpointTrimsTrailingSlash() {
        String result = McpClientCache.normalizeEndpoint(
                "http://localhost:8080/mcp/");

        assertThat(result)
                .isEqualTo("http://localhost:8080/mcp");
    }

    @Test
    void normalizeEndpointLowercasesSchemeAndHost() {
        String result = McpClientCache.normalizeEndpoint(
                "HTTP://MyHost.COM/MCP");

        assertThat(result)
                .isEqualTo("http://myhost.com/MCP");
    }

    @Test
    void invalidEndpointSchemeRejected() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1",
                "ftp://localhost:8080/mcp",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        assertThatThrownBy(() ->
                cache.getOrCreate("tenant-1", conn))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("http or https");
    }

    @Test
    void blankEndpointRejected() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1", "   ",
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        assertThatThrownBy(() ->
                cache.getOrCreate("tenant-1", conn))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
    }

    @Test
    void nullEndpointRejected() {
        ToolServerConnection conn = connection(
                "srv-1", "Server1", null,
                new ToolServerAuth(
                        AuthStrategy.BEARER_TOKEN, "tok", null));

        assertThatThrownBy(() ->
                cache.getOrCreate("tenant-1", conn))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
    }

    @Test
    void shutdownClosesAllClientsAndClearsCache() {
        ToolServerAuth auth = new ToolServerAuth(
                AuthStrategy.BEARER_TOKEN, "tok", null);
        cache.getOrCreate("t1",
                connection("1", "A", "http://a", auth));
        cache.getOrCreate("t2",
                connection("2", "B", "http://b", auth));

        assertThat(cache.size()).isEqualTo(2);

        cache.shutdown();

        assertThat(cache.size()).isZero();
    }
}
