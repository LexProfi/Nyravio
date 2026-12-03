/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.hc.core5.http.ContentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class McpPinnedHttpClientTest {
    private HttpServer server;
    private final AtomicReference<String> lastReceivedContentType = new AtomicReference<>();
    private final AtomicReference<String> lastReceivedBody = new AtomicReference<>();

    @AfterEach
    void teardown() {
        if (server != null) server.stop(0);
    }

    @Test
    void rejectsLoopbackWhenPrivateNetworkOptInIsDisabled() {
        assertThatThrownBy(() -> new McpPinnedHttpClient(
                "https://127.0.0.1:443/mcp", false, Duration.ofSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited network");
    }

    @Test
    void lanModeStillRejectsPublicPlaintextHttpDestinations() throws Exception {
        String publicEndpoint = "http://8.8.8.8:80/mcp";
        try (var client = new McpPinnedHttpClient(
                publicEndpoint, true, Duration.ofSeconds(2))) {
            var request = HttpRequest.newBuilder(URI.create(publicEndpoint))
                    .GET().build();
            assertThatThrownBy(() -> client.send(
                    request, "", null, Duration.ofSeconds(2), null))
                    .isInstanceOf(IOException.class);
        }
    }

    @Test
    void endpointHostCannotChangeAfterPolicyValidation() throws Exception {
        startServer();
        String pinned = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(pinned, true,
                Duration.ofSeconds(2))) {
            var differentHost = HttpRequest.newBuilder(URI.create(url("localhost")))
                    .GET().build();
            assertThatThrownBy(() -> client.send(
                    differentHost, "", null, Duration.ofSeconds(2), null))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("host changed");
        }
    }

    @Test
    void validatesGetAndPostAndDoesNotFollowRedirects() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            var get = HttpRequest.newBuilder(URI.create(endpoint))
                    .GET().build();
            var getResponse = client.send(get, "", null,
                    Duration.ofSeconds(2), null);
            try (var body = getResponse.body()) {
                assertThat(getResponse.statusCode()).isEqualTo(200);
                assertThat(new String(body.readAllBytes(), StandardCharsets.UTF_8))
                        .isEqualTo("GET");
            }

            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString("{\"x\":1}"))
                    .header("Content-Type", "application/json").build();
            var postResponse = client.send(post, "{\"x\":1}",
                    ContentType.APPLICATION_JSON, Duration.ofSeconds(2), null);
            try (var body = postResponse.body()) {
                assertThat(postResponse.statusCode()).isEqualTo(200);
                assertThat(new String(body.readAllBytes(), StandardCharsets.UTF_8))
                        .isEqualTo("POST");
            }

            var redirect = HttpRequest.newBuilder(
                    URI.create(endpoint + "/redirect")).GET().build();
            var redirectResponse = client.send(redirect, "", null,
                    Duration.ofSeconds(2), null);
            try (var body = redirectResponse.body()) {
                assertThat(redirectResponse.statusCode()).isEqualTo(302);
            }
        }
    }

    @Test
    void jsonRpcPostSendsApplicationJsonContentType() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            // Send a JSON-RPC POST with an inbound Content-Type that is NOT
            // application/json. The client must use the explicit contentType
            // parameter and ignore the inbound header.
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString("{\"method\":\"test\"}"))
                    .header("Content-Type", "text/xml")
                    .build();
            var response = client.send(post, "{\"method\":\"test\"}",
                    ContentType.APPLICATION_JSON, Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedContentType.get())
                    .isNotNull()
                    .contains("application/json")
                    .doesNotContain("text/xml");
        }
    }

    @Test
    void oauthPostSendsFormUrlencodedContentType() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            String form = "grant_type=authorization_code&code=test-code";
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .build();
            var response = client.send(post, form,
                    ContentType.APPLICATION_FORM_URLENCODED,
                    Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedContentType.get())
                    .isNotNull()
                    .contains("application/x-www-form-urlencoded");
            assertThat(lastReceivedBody.get())
                    .isEqualTo(form);
        }
    }

    @Test
    void attackerCannotInjectContentTypeViaRequestHeaders() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            // Attacker tries to send form-urlencoded Content-Type on a JSON-RPC
            // path. The explicit contentType parameter (APPLICATION_JSON) must
            // override the inbound header.
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\"}"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .build();
            var response = client.send(post, "{\"jsonrpc\":\"2.0\"}",
                    ContentType.APPLICATION_JSON, Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedContentType.get())
                    .isNotNull()
                    .contains("application/json")
                    .doesNotContain("form-urlencoded");
        }
    }

    @Test
    void unicodeInFormBodyIsPreservedCorrectly() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            String form = "name=%D0%90%D0%BB%D0%B5%D0%BA%D1%81&value=%E2%9C%93";
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            var response = client.send(post, form,
                    ContentType.APPLICATION_FORM_URLENCODED,
                    Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedBody.get()).isEqualTo(form);
        }
    }

    @Test
    void sendJsonUsesApplicationJsonContentType() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            // AUD-R16-01: sendJson() convenience method should always use
            // application/json and faithfully transmit the pre-serialized body.
            String json = "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\"}";
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            var response = client.sendJson(post, json,
                    Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedContentType.get())
                    .isNotNull()
                    .contains("application/json");
            assertThat(lastReceivedBody.get()).isEqualTo(json);
        }
    }

    @Test
    void unicodeInJsonBodyIsPreservedCorrectly() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            String json = "{\"name\":\"Алекс\",\"emoji\":\"✓\"}";
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            var response = client.send(post, json,
                    ContentType.APPLICATION_JSON, Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lastReceivedBody.get()).isEqualTo(json);
        }
    }

    private String url(String host) {
        return "http://" + host + ":" + server.getAddress().getPort() + "/mcp";
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            String method = exchange.getRequestMethod();
            var ct = exchange.getRequestHeaders().getFirst("Content-Type");
            if (ct != null) lastReceivedContentType.set(ct);
            byte[] raw = exchange.getRequestBody().readAllBytes();
            if (raw.length > 0) lastReceivedBody.set(new String(raw, StandardCharsets.UTF_8));
            byte[] body = method.getBytes(StandardCharsets.UTF_8);
            if (exchange.getRequestURI().getPath().endsWith("/redirect")) {
                exchange.getResponseHeaders().set("Location", "/internal");
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                try (var stream = exchange.getResponseBody()) {
                    stream.write(body);
                }
            }
        });
        server.start();
    }
}
