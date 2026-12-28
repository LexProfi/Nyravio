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
package ai.evacortex.nyravio.net;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.net.ssl.SSLSession;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class SsrfSafeTransport implements AutoCloseable {

    private final CloseableHttpClient strictClient;
    private final CloseableHttpClient permissiveClient;

    public SsrfSafeTransport(TransportProperties properties) {
        this.strictClient = buildClient(false, properties);
        this.permissiveClient = buildClient(true, properties);
    }

    public SsrfSafeTransport() {
        this(new TransportProperties(0, 0, 0, 0));
    }

    /**
     * Sends an HTTP request through the SSRF-safe transport.
     * Blocks until the response headers are received. The response body
     * stream must be closed by the caller.
     *
     * @param request  the JDK HttpRequest to send
     * @param timeout  per-request read/response timeout
     * @return response with an open InputStream body
     */
    public HttpResponse<InputStream> send(HttpRequest request, Duration timeout)
            throws IOException {
        return send(request, timeout, false);
    }

    /**
     * Sends an HTTP request with optional private-network access.
     */
    public HttpResponse<InputStream> send(HttpRequest request, Duration timeout,
                                           boolean allowPrivateNetworks)
            throws IOException {
        return send(request, timeout, allowPrivateNetworks, ignored -> {});
    }

    /** Register the exchange abort before waiting for headers or reading a streaming entity. */
    public HttpResponse<InputStream> send(HttpRequest request, Duration timeout,
                                           boolean allowPrivateNetworks, Consumer<Runnable> onCancel)
            throws IOException {
        return send(request, null, timeout, allowPrivateNetworks, onCancel);
    }

    public HttpResponse<InputStream> send(HttpRequest request, Duration connect, Duration timeout,
                                           boolean allowPrivateNetworks, Consumer<Runnable> onCancel)
            throws IOException {
        HttpUriRequestBase outbound = convertToHc5(request);
        onCancel.accept(outbound::cancel);
        return execute(allowPrivateNetworks ? permissiveClient : strictClient, request, outbound, connect, timeout);
    }

    /**
     * Sends a request and reads the response body as a bounded string.
     */
    public HttpResponse<String> sendBounded(HttpRequest request,
                                             Duration timeout, int maxBytes)
            throws IOException {
        return sendBounded(request, timeout, maxBytes, false);
    }

    /**
     * Sends a request and reads the response body as a bounded string
     * with optional private-network access.
     */
    public HttpResponse<String> sendBounded(HttpRequest request,
                                             Duration timeout, int maxBytes,
                                             boolean allowPrivateNetworks)
            throws IOException {
        HttpResponse<InputStream> streamResponse =
                send(request, timeout, allowPrivateNetworks);
        return readBounded(streamResponse, maxBytes);
    }

    private static HttpResponse<String> readBounded(HttpResponse<InputStream> streamResponse, int maxBytes)
            throws IOException {
        try (InputStream body = streamResponse.body()) {
            InputStream bounded = BoundedBodyHandler.bounded(body, maxBytes);
            String text = new String(bounded.readAllBytes(),
                    StandardCharsets.UTF_8);
            return new StringResponse(streamResponse.request(),
                    streamResponse.statusCode(), streamResponse.headers(),
                    text);
        }
    }

    /** Bounds the whole exchange, including a response body that never finishes. */
    public HttpResponse<String> sendBoundedUntil(HttpRequest request, long deadlineNanos, int maxBytes,
                                                boolean allowPrivateNetworks, ScheduledExecutorService scheduler,
                                                Consumer<Runnable> onCancel) throws IOException {
        if (Thread.currentThread().isInterrupted() || deadlineNanos - System.nanoTime() <= 0) {
            throw new java.io.InterruptedIOException("Outbound exchange cancelled or expired");
        }
        HttpUriRequestBase outbound = convertToHc5(request);
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new java.net.SocketTimeoutException("Outbound exchange deadline exceeded");
        }
        AtomicBoolean active = new AtomicBoolean(true);
        Runnable abort = () -> {
            if (active.compareAndSet(true, false)) {
                outbound.cancel();
            }
        };
        var timer = scheduler.schedule(abort, remaining, TimeUnit.NANOSECONDS);
        try {
            onCancel.accept(abort);
            var client = allowPrivateNetworks ? permissiveClient : strictClient;
            return readBounded(execute(client, request, outbound, null, Duration.ofNanos(remaining)), maxBytes);
        } finally {
            active.set(false);
            timer.cancel(false);
        }
    }

    /**
     * Creates a Spring RestClient backed by the SSRF-safe strict transport.
     * Suitable for services that use RestClient for outbound calls to
     * admin-configurable URLs.
     */
    public RestClient newRestClient() {
        return newRestClient(false);
    }

    /**
     * Creates a Spring RestClient backed by the SSRF-safe transport.
     *
     * @param allowPrivateNetworks use the permissive resolver
     */
    public RestClient newRestClient(boolean allowPrivateNetworks) {
        CloseableHttpClient hc5 = allowPrivateNetworks
                ? permissiveClient : strictClient;
        var factory = new HttpComponentsClientHttpRequestFactory(hc5);
        return RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public void close() throws IOException {
        try {
            strictClient.close();
        } finally {
            permissiveClient.close();
        }
    }

    // ConnectionConfig is shared by the pool. Only the request override
    // can distinguish two provider registrations using the same route.
    @SuppressWarnings("deprecation")
    private static void applyConnectTimeout(RequestConfig.Builder config, Duration connect) {
        config.setConnectTimeout(Timeout.ofMilliseconds(Math.max(1, connect.toMillis())));
    }

    private HttpResponse<InputStream> execute(CloseableHttpClient client, HttpRequest request,
                                               HttpUriRequestBase hcRequest, Duration connect, Duration timeout)
            throws IOException {
        long timeoutMs = Math.max(1, timeout.toMillis());
        var config = RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.ofMilliseconds(timeoutMs))
                .setResponseTimeout(Timeout.ofMilliseconds(timeoutMs));
        if (connect != null) applyConnectTimeout(config, connect);
        hcRequest.setConfig(config.build());

        ClassicHttpResponse hcResponse;
        try {
            hcResponse = client.executeOpen(null, hcRequest, null);
        } catch (RuntimeException e) {
            hcRequest.cancel();
            throw e;
        }

        try {
            int status = hcResponse.getCode();
            Map<String, List<String>> headerMap = new LinkedHashMap<>();
            for (Header header : hcResponse.getHeaders()) {
                headerMap.computeIfAbsent(header.getName(),
                        k -> new ArrayList<>()).add(header.getValue());
            }
            HttpHeaders headers = HttpHeaders.of(headerMap,
                    (name, value) -> true);

            InputStream raw = hcResponse.getEntity() != null
                    ? hcResponse.getEntity().getContent()
                    : new ByteArrayInputStream(new byte[0]);
            InputStream body = new FilterInputStream(raw) {
                private final AtomicBoolean closed = new AtomicBoolean();
                @Override
                public void close() throws IOException {
                    if (!closed.compareAndSet(false, true)) {
                        return;
                    }
                    try {
                        super.close();
                    } finally {
                        hcResponse.close();
                    }
                }
            };
            return new StreamResponse(request, status, headers, body);
        } catch (Exception e) {
            try { hcResponse.close(); } catch (IOException ignored) { }
            if (e instanceof IOException io) throw io;
            throw new IOException("Failed to process outbound response", e);
        }
    }

    private static HttpUriRequestBase convertToHc5(HttpRequest request)
            throws IOException {
        String method = request.method();
        URI uri = request.uri();

        HttpUriRequestBase hcRequest;
        if ("GET".equalsIgnoreCase(method)) {
            hcRequest = new HttpGet(uri);
        } else if ("POST".equalsIgnoreCase(method)) {
            HttpPost post = new HttpPost(uri);
            if (request.bodyPublisher().isPresent()) {
                var publisher = request.bodyPublisher().get();
                var collector = new BodyCollector();
                publisher.subscribe(collector);
                byte[] bodyBytes = collector.collected();
                ContentType contentType = ContentType.parse(
                        request.headers().firstValue("Content-Type")
                                .orElse("application/json"));
                post.setEntity(new ByteArrayEntity(bodyBytes, contentType));
            }
            hcRequest = post;
        } else {
            throw new IOException("Unsupported outbound HTTP method: " + method);
        }

        // Copy headers, skip synthetic ones managed by HC5.
        request.headers().map().forEach((name, values) -> {
            if (!name.equalsIgnoreCase("Content-Length")
                    && !name.equalsIgnoreCase("Host")
                    && !name.equalsIgnoreCase("Content-Type")) {
                for (String value : values) {
                    hcRequest.addHeader(name, value);
                }
            }
        });
        return hcRequest;
    }

    private static CloseableHttpClient buildClient(boolean allowPrivateNetworks,
                                                    TransportProperties props) {
        var resolver = new ValidatingDnsResolver(allowPrivateNetworks);
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(resolver)
                .setMaxConnTotal(props.maxConnectionsTotal())
                .setMaxConnPerRoute(props.maxConnectionsPerRoute())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofSeconds(props.defaultConnectTimeoutSeconds())).build())
                .setDefaultSocketConfig(SocketConfig.custom()
                        .setSoTimeout(Timeout.ofSeconds(props.defaultSocketTimeoutSeconds())).build())
                .build();
        return HttpClients.custom()
                .setConnectionManager(manager)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .build();
    }

    /**
     * Subscriber that collects body bytes from a
     * {@link HttpRequest.BodyPublisher} with error propagation, a size
     * limit and a bounded wait to prevent unbounded memory and hangs.
     */
    private static final class BodyCollector
            implements java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer> {

        private static final int MAX_BODY_BYTES = 128 * 1024 * 1024; // 128 MiB
        private static final long COLLECT_TIMEOUT_SECONDS = 120;

        private final java.io.ByteArrayOutputStream buffer =
                new java.io.ByteArrayOutputStream();
        private final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        private volatile Throwable error;
        private volatile java.util.concurrent.Flow.Subscription subscription;
        private int written;

        @Override
        public void onSubscribe(java.util.concurrent.Flow.Subscription sub) {
            this.subscription = sub;
            sub.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(java.nio.ByteBuffer item) {
            int remaining = item.remaining();
            if (written + remaining > MAX_BODY_BYTES) {
                error = new IOException(
                        "Request body exceeds maximum allowed size ("
                                + MAX_BODY_BYTES + " bytes)");
                subscription.cancel();
                latch.countDown();
                return;
            }
            byte[] bytes = new byte[remaining];
            item.get(bytes);
            buffer.write(bytes, 0, bytes.length);
            written += bytes.length;
        }

        @Override
        public void onError(Throwable throwable) {
            error = throwable;
            latch.countDown();
        }

        @Override
        public void onComplete() {
            latch.countDown();
        }

        byte[] collected() throws IOException {
            try {
                if (!latch.await(COLLECT_TIMEOUT_SECONDS,
                        java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IOException(
                            "Timed out collecting request body after "
                                    + COLLECT_TIMEOUT_SECONDS + "s");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(
                        "Interrupted while collecting request body", e);
            }
            if (error != null) {
                if (error instanceof IOException io) throw io;
                throw new IOException(
                        "Failed to collect request body", error);
            }
            return buffer.toByteArray();
        }
    }

    private record StreamResponse(HttpRequest request, int statusCode,
                                   HttpHeaders headers, InputStream body)
            implements HttpResponse<InputStream> {
        @Override
        public Optional<HttpResponse<InputStream>> previousResponse() {
            return Optional.empty();
        }
        @Override
        public URI uri() { return request.uri(); }
        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }
    }

    private record StringResponse(HttpRequest request, int statusCode,
                                   HttpHeaders headers, String body)
            implements HttpResponse<String> {
        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }
        @Override
        public URI uri() { return request.uri(); }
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
