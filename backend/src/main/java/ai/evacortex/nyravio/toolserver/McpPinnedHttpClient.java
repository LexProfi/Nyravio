/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.llm.ExecutionControl;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLSession;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.entity.EntityTemplate;
import org.apache.hc.core5.http.ContentType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.core5.util.Timeout;

/**
 * Production-only HTTP transport. The HTTP connector consumes the exact
 * InetAddress objects verified by its DnsResolver. There is no second,
 * unchecked DNS lookup between endpoint-policy evaluation and connect.
 *
 * TLS SNI / hostname verification continue to use the original URI host.
 * Redirects, system proxies, transparent retries, cookies and compression
 * are disabled; the pool is bounded per MCP connection.
 */
final class McpPinnedHttpClient implements AutoCloseable {
    private final CloseableHttpClient client;
    private final String expectedHost;
    private final boolean allowPrivateNetworks;

    McpPinnedHttpClient(String endpoint, boolean allowPrivateNetworks,
                        Duration connectTimeout) {
        URI uri = McpEndpointPolicy.validate(endpoint, allowPrivateNetworks);
        this.expectedHost = uri.getHost();
        this.allowPrivateNetworks = allowPrivateNetworks;
        final boolean plaintextTransport = "http".equalsIgnoreCase(uri.getScheme());
        long connectMs = Math.max(1, connectTimeout.toMillis());
        DnsResolver checkedResolver = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                if (!expectedHost.equalsIgnoreCase(host)) {
                    throw new UnknownHostException("Unexpected MCP destination");
                }
                InetAddress[] resolved = InetAddress.getAllByName(host);
                if (resolved.length == 0) {
                    throw new UnknownHostException("Empty MCP DNS answer");
                }
                for (InetAddress address : resolved) {
                    if (!McpPinnedHttpClient.this.allowPrivateNetworks) {
                        if (McpEndpointPolicy.isForbiddenAddress(address)) {
                            throw new UnknownHostException("Prohibited MCP destination");
                        }
                    } else if (plaintextTransport) {
                        byte[] bytes = address.getAddress();
                        boolean privateV6 = address instanceof java.net.Inet6Address
                                && (bytes[0] & 0xfe) == 0xfc;
                        if (!(address.isLoopbackAddress()
                                || address.isSiteLocalAddress() || privateV6)) {
                            throw new UnknownHostException(
                                    "Plaintext MCP HTTP is restricted to trusted private destinations");
                        }
                    }
                }
                // The caller connects using this checked array, never
                // resolves the name again in a different HTTP stack.
                return resolved;
            }

            @Override
            public String resolveCanonicalHostname(String host) throws UnknownHostException {
                if (!expectedHost.equalsIgnoreCase(host)) {
                    throw new UnknownHostException("Unexpected MCP destination");
                }
                return host;
            }
        };
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(checkedResolver)
                .setMaxConnTotal(4)
                .setMaxConnPerRoute(4)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofMilliseconds(connectMs)).build())
                .setDefaultSocketConfig(SocketConfig.custom()
                        .setSoTimeout(Timeout.ofSeconds(35)).build())
                .build();
        client = HttpClients.custom()
                .setConnectionManager(manager)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .disableContentCompression()
                .build();
    }

    /**
     * Send with a pre-validated JSON body. Serializes the JsonNode using
     * the caller's configured ObjectMapper, maintaining configuration
     * consistency. Used by MCP JSON-RPC transport.
     */
    HttpResponse<InputStream> send(HttpRequest request, JsonNode jsonBody,
                                   ObjectMapper mapper, Duration timeout,
                                   ExecutionControl control)
            throws IOException {
        String serialized;
        try {
            serialized = mapper.writeValueAsString(jsonBody);
        } catch (JacksonException e) {
            throw new IOException("Failed to serialize MCP JSON-RPC body", e);
        }
        return send(request, serialized, ContentType.APPLICATION_JSON, timeout, control);
    }

    /**
     * Send with a pre-serialized JSON body. Convenience method for callers
     * that have already serialized their payload (single-pass serialization,
     * AUD-R16-01). Content-Type is always application/json.
     */
    HttpResponse<InputStream> sendJson(HttpRequest request, String serializedJson,
                                       Duration timeout, ExecutionControl control)
            throws IOException {
        return send(request, serializedJson, ContentType.APPLICATION_JSON, timeout, control);
    }

    /**
     * Send with a raw string body and explicit Content-Type. The content
     * type is determined by the trusted internal caller, not by arbitrary
     * request headers. Used by MCP OAuth (form-urlencoded) and GET requests.
     */
    HttpResponse<InputStream> send(HttpRequest request, String body,
                                   ContentType contentType,
                                   Duration timeout, ExecutionControl control)
            throws IOException {
        if (!expectedHost.equalsIgnoreCase(request.uri().getHost())) {
            throw new IOException("MCP outbound host changed unexpectedly");
        }
        HttpUriRequestBase post;
        if ("GET".equalsIgnoreCase(request.method())) {
            post = new HttpGet(request.uri());
        } else if ("POST".equalsIgnoreCase(request.method())) {
            HttpPost httpPost = new HttpPost(request.uri());
            // Content-Type is determined by the caller's explicit parameter:
            // JSON-RPC → APPLICATION_JSON, OAuth → APPLICATION_FORM_URLENCODED.
            // EntityTemplate with IOCallback writes the body through a stream
            // callback. This outgoing HTTP client entity is not an XSS sink —
            // it feeds an upstream MCP server, not a browser.
            if (contentType == null) {
                throw new IOException("POST requests require an explicit Content-Type");
            }
            byte[] payload = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            httpPost.setEntity(new EntityTemplate(
                    payload.length, contentType,
                    out -> out.write(payload)));
            post = httpPost;
        } else {
            throw new IOException("Unsupported outbound MCP method");
        }
        request.headers().map().forEach((name, values) -> {
            // Content-Length and Host are managed by the HTTP client.
            // Content-Type is explicitly set via the contentType parameter —
            // propagating the inbound value would let a caller override
            // the trusted transport encoding.
            if (!name.equalsIgnoreCase("Content-Length")
                    && !name.equalsIgnoreCase("Host")
                    && !name.equalsIgnoreCase("Content-Type")) {
                for (String value : values) {
                    post.addHeader(name, value);
                }
            }
        });
        post.setConfig(RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.ofMilliseconds(
                        Math.max(1, timeout.toMillis())))
                .setResponseTimeout(Timeout.ofMilliseconds(
                        Math.max(1, timeout.toMillis())))
                .build());
        // Atomic cancellation registration before starting I/O; the network
        // call must not block the cancellation monitor.
        if (control != null) {
            control.startIfActive(() -> {
                control.onCancel(post::cancel);
                return post;
            });
        }
        ClassicHttpResponse response;
        try {
            response = client.executeOpen(null, post, null);
        } catch (RuntimeException e) {
            post.cancel();
            throw e;
        }
        try {
            int status = response.getCode();
            Map<String, List<String>> headerMap = new LinkedHashMap<>();
            for (Header header : response.getHeaders()) {
                headerMap.computeIfAbsent(header.getName(),
                        ignored -> new ArrayList<>()).add(header.getValue());
            }
            InputStream raw = response.getEntity() != null
                    ? response.getEntity().getContent()
                    : new ByteArrayInputStream(new byte[0]);
            InputStream responseBody = new FilterInputStream(raw) {
                private final AtomicBoolean closed = new AtomicBoolean();
                @Override
                public void close() throws IOException {
                    if (!closed.compareAndSet(false, true)) {
                        return;
                    }
                    try {
                        super.close();
                    } finally {
                        response.close();
                    }
                }
            };
            if (control != null) {
                control.onCancel(() -> {
                    try {
                        responseBody.close();
                    } catch (IOException ignored) {
                        // Transport shutdown is best effort.
                    }
                });
            }
            return new Response(request, status,
                    HttpHeaders.of(headerMap, (name, value) -> true), responseBody);
        } catch (Exception e) {
            try {
                response.close();
            } catch (IOException ignored) {
                // Preserve the original parse/connection failure.
            }
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException("Failed to open MCP response body", e);
        }
    }

    @Override
    public void close() throws IOException {
        client.close();
    }

    private record Response(HttpRequest request, int statusCode,
                            HttpHeaders headers, InputStream body)
            implements HttpResponse<InputStream> {
        @Override
        public Optional<HttpResponse<InputStream>> previousResponse() {
            return Optional.empty();
        }
        @Override
        public URI uri() {
            return request.uri();
        }
        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }
    }
}
