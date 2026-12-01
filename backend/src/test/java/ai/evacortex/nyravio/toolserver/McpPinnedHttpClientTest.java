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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class McpPinnedHttpClientTest {
    private HttpServer server;
    private final AtomicReference<String> lastReceivedContentType = new AtomicReference<>();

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
            // DNS resolution returns the literal address; policy blocks it
            // before a TCP socket can be opened, even with LAN opt-in.
            assertThatThrownBy(() -> client.send(
                    request, "", Duration.ofSeconds(2), null))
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
                    differentHost, "", Duration.ofSeconds(2), null))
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
            var getResponse = client.send(get, "", Duration.ofSeconds(2), null);
            try (var body = getResponse.body()) {
                assertThat(getResponse.statusCode()).isEqualTo(200);
                assertThat(new String(body.readAllBytes(), StandardCharsets.UTF_8))
                        .isEqualTo("GET");
            }

            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString("{\"x\":1}"))
                    .header("Content-Type", "application/json").build();
            var postResponse = client.send(post, "{\"x\":1}",
                    Duration.ofSeconds(2), null);
            try (var body = postResponse.body()) {
                assertThat(postResponse.statusCode()).isEqualTo(200);
                assertThat(new String(body.readAllBytes(), StandardCharsets.UTF_8))
                        .isEqualTo("POST");
            }

            var redirect = HttpRequest.newBuilder(
                    URI.create(endpoint + "/redirect")).GET().build();
            var redirectResponse = client.send(redirect, "",
                    Duration.ofSeconds(2), null);
            try (var body = redirectResponse.body()) {
                assertThat(redirectResponse.statusCode()).isEqualTo(302);
            }
        }
    }

    @Test
    void postAlwaysSendsApplicationJsonContentType() throws Exception {
        startServer();
        String endpoint = url("127.0.0.1");
        try (var client = new McpPinnedHttpClient(endpoint, true,
                Duration.ofSeconds(2))) {
            // Send a POST with an inbound Content-Type that is NOT application/json.
            // The client must override this and send application/json regardless.
            var post = HttpRequest.newBuilder(URI.create(endpoint))
                    .POST(HttpRequest.BodyPublishers.ofString("{\"method\":\"test\"}"))
                    .header("Content-Type", "text/xml")
                    .build();
            var response = client.send(post, "{\"method\":\"test\"}",
                    Duration.ofSeconds(2), null);
            try (var body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
            }
            // Verify the server received application/json, not text/xml
            assertThat(lastReceivedContentType.get())
                    .isNotNull()
                    .contains("application/json")
                    .doesNotContain("text/xml");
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
