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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP client for the external document extraction service (spec §3.5).
 *
 * <p>Sends binary file content via multipart/form-data to the configured
 * extractor endpoint and returns the extracted text. Prefers the markdown
 * rendering when available, falling back to plain text.
 */
@Component
class DocumentExtractorClient {

    private static final Logger log = LoggerFactory.getLogger(DocumentExtractorClient.class);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String extractorUrl;
    private final int timeoutSeconds;
    private final String profile;
    private final boolean ocrEnabled;

    /** IP-pinned base URL — requests connect to the resolved IP, not DNS. */
    private final String pinnedBaseUrl;

    DocumentExtractorClient(ExternalServiceUrlProperties serviceUrls,
                            IngestionProperties config,
                            ObjectMapper objectMapper,
                            OutboundEndpointValidator endpointValidator) {
        this.extractorUrl = serviceUrls.extractorUrl();
        this.timeoutSeconds = config.extractorTimeoutSeconds();
        this.profile = config.extractorProfile();
        this.ocrEnabled = config.ocrEnabled();
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(timeoutSeconds, 30)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        if (isConfigured()) {
            endpointValidator.validate(this.extractorUrl,
                    serviceUrls.allowPrivateNetworks());
            // DNS pinning: resolve once at startup and lock the IP address.
            // Prevents DNS rebinding between the SSRF validation above and
            // actual HTTP requests — the JDK HttpClient would otherwise
            // perform its own unchecked DNS resolution per request.
            URI parsed = URI.create(this.extractorUrl.strip());
            this.pinnedBaseUrl = pinUrl(parsed);
        } else {
            this.pinnedBaseUrl = null;
        }
    }

    private static String pinUrl(URI uri) {
        String host = uri.getHost();
        try {
            InetAddress resolved = InetAddress.getByName(host);
            String ip = resolved.getHostAddress();
            // IPv6 addresses must be wrapped in brackets for URI syntax
            String ipHost = resolved instanceof java.net.Inet6Address
                    ? "[" + ip + "]" : ip;
            int port = uri.getPort();
            String portPart = port > 0 ? ":" + port : "";
            String path = uri.getRawPath() != null ? uri.getRawPath() : "";
            return uri.getScheme() + "://" + ipHost + portPart + path;
        } catch (UnknownHostException e) {
            // Fail closed: if DNS pinning fails, do not fall back to the
            // original hostname — that would allow DNS TOCTOU bypass.
            throw new IllegalStateException(
                    "DNS pinning failed for extractor host " + host + ": " + e.getMessage(), e);
        }
    }

    boolean isConfigured() {
        return extractorUrl != null && !extractorUrl.isBlank();
    }

    /**
     * Extract text from a binary file.
     *
     * @return extracted text, or empty if the extractor is not configured
     * @throws IOException if the extractor call fails
     */
    Optional<String> extract(byte[] fileBytes, String filename, String contentType)
            throws IOException {
        if (!isConfigured()) {
            return Optional.empty();
        }

        if (isTikaEndpoint()) {
            return extractViaTika(fileBytes, filename, contentType);
        }

        return extractViaCustomProtocol(fileBytes, filename, contentType);
    }

    private boolean isTikaEndpoint() {
        return "tika".equalsIgnoreCase(profile) || extractorUrl.contains(":9998");
    }

    private Optional<String> extractViaTika(byte[] fileBytes,
                                            String filename,
                                            String contentType)
            throws IOException {
        String base = pinnedBaseUrl.endsWith("/")
                ? pinnedBaseUrl : pinnedBaseUrl + "/";
        // The request URI uses the IP-pinned base URL for SSRF prevention
        // (DNS pinning). We do NOT set a Host header because JDK HttpClient
        // treats it as a restricted header and silently ignores manual values.
        // Tika does not perform hostname-based virtual hosting, so the
        // IP-derived Host header is acceptable.
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base + "tika"))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type", contentType)
                .header("Accept", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(fileBytes))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(
                    request, BoundedBodyHandler.ofString(10_485_760));

            if (response.statusCode() >= 400) {
                throw new IOException("Tika returned HTTP " + response.statusCode());
            }

            String text = response.body();
            if (text == null || text.isBlank()) {
                throw new IOException("Tika returned empty content for " + filename);
            }
            return Optional.of(text.strip());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Tika extraction interrupted", e);
        }
    }

    private Optional<String> extractViaCustomProtocol(byte[] fileBytes,
                                                       String filename,
                                                       String contentType)
            throws IOException {
        String boundary = "----NyravioExtract"
                + UUID.randomUUID().toString().replace("-", "");
        byte[] body = buildMultipartBody(boundary, fileBytes, filename, contentType);

        // Host header not set — see extractViaTika() for rationale.
        // IP-pinned URL is intentional (SSRF prevention via DNS pinning).
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(pinnedBaseUrl.endsWith("/")
                        ? pinnedBaseUrl + "extract"
                        : pinnedBaseUrl + "/extract"))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type",
                        "multipart/form-data; boundary=" + boundary)
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(
                    request, BoundedBodyHandler.ofString(10_485_760));

            if (response.statusCode() >= 400) {
                throw new IOException("Extractor returned HTTP "
                        + response.statusCode()
                        + ": " + truncate(response.body(), 500));
            }

            return Optional.of(parseExtractedText(response.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Extraction interrupted", e);
        }
    }

    private String parseExtractedText(String responseBody) throws IOException {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            // Prefer markdown rendering, fall back to plain text
            JsonNode markdown = root.get("markdown");
            if (markdown != null && markdown.isString() && !markdown.asString().isBlank()) {
                return markdown.asString();
            }
            JsonNode text = root.get("text");
            if (text != null && text.isString() && !text.asString().isBlank()) {
                return text.asString();
            }
            throw new IOException("Extractor response contained neither 'markdown' nor 'text'");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Failed to parse extractor response: " + e.getMessage(), e);
        }
    }

    private byte[] buildMultipartBody(String boundary, byte[] fileBytes,
                                       String filename, String contentType) {
        List<byte[]> parts = new ArrayList<>();
        String crlf = "\r\n";
        String boundaryLine = "--" + boundary;

        // File part
        parts.add((boundaryLine + crlf
                + "Content-Disposition: form-data; name=\"file\"; filename=\""
                + sanitizeFilename(filename) + "\"" + crlf
                + "Content-Type: " + contentType.replace("\r", "").replace("\n", "") + crlf
                + crlf).getBytes(StandardCharsets.UTF_8));
        parts.add(fileBytes);
        parts.add(crlf.getBytes(StandardCharsets.UTF_8));

        // Profile part
        parts.add(formField(boundaryLine, "profile", profile));

        // OCR enabled part
        parts.add(formField(boundaryLine, "ocr_enabled", String.valueOf(ocrEnabled)));

        // Closing boundary
        parts.add((boundaryLine + "--" + crlf).getBytes(StandardCharsets.UTF_8));

        int totalLength = parts.stream().mapToInt(p -> p.length).sum();
        byte[] body = new byte[totalLength];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, body, offset, part.length);
            offset += part.length;
        }
        return body;
    }

    private static byte[] formField(String boundaryLine, String name, String value) {
        String crlf = "\r\n";
        return (boundaryLine + crlf
                + "Content-Disposition: form-data; name=\"" + name + "\"" + crlf
                + crlf
                + value + crlf).getBytes(StandardCharsets.UTF_8);
    }

    private static String sanitizeFilename(String filename) {
        if (filename == null) return "document";
        return filename.replace("\"", "_").replace("\r", "").replace("\n", "");
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
    }
}
