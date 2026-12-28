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

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import org.apache.hc.core5.net.URIBuilder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
record ModelDiscovery(ProviderAuthenticator auth, OutboundEndpointValidator validator,
                      SsrfSafeTransport transport, ScheduledExecutorService scheduler, ObjectMapper mapper) {
    // One bounded page per action. Native Ollama metadata may include a large token vocabulary.
    private static final int PAGE_BYTES = 512 * 1024;
    private static final int ROW_LIMIT = 500;
    private static final Duration LIMIT = Duration.ofSeconds(10);

    record Item(String id, String name, Integer reported, Integer running, Integer output, boolean embeddingOnly, List<String> capabilities) {}
    record Result(String status, List<Item> items, String cursor, boolean partial) {
        static Result error(String status) {
            return new Result(status, List.of(), null, false);
        }
    }
    private static final class Failure extends RuntimeException {
        Failure(String code) { super(code); }
    }

    Result discover(ProviderConnection c, String tenant, boolean ollama, String id, String cursor,
                    BooleanSupplier current) {
        if (!c.enabled() || ollama && c.providerType() != ProviderType.LOCAL
                || c.baseUrl().contains("?") || c.baseUrl().contains("#")) return Result.error("UNAVAILABLE");
        if (!c.managedCredential() && c.authStrategy() != AuthStrategy.NONE
                && (c.credential() == null || c.credential().isBlank())) return Result.error("CREDENTIAL");
        if (id != null && (!validId(id) || !c.allowsModel(id))) return Result.error("RESTRICTED");
        if (cursor != null && (cursor.isBlank() || cursor.length() > 1024 || id != null)) return Result.error("INVALID");
        long deadline = System.nanoTime() + LIMIT.toNanos();
        try {
            if (ollama && id != null) {
                JsonNode details = exchange(c, tenant, "/api/show", id, null, current, deadline);
                var caps = details.path("capabilities");
                var info = details.path("model_info");
                if (!info.isObject() && !caps.isArray()) return Result.error("INVALID");
                Integer reported = limit(info.path(info.path("general.architecture").asString("") + ".context_length"));
                Integer running = null;
                boolean partial = false;
                try {
                    var loaded = exchange(c, tenant, "/api/ps", null, null, current, deadline).path("models");
                    int count = 0;
                    for (var row : loaded) {
                        if (++count > ROW_LIMIT) break;
                        if (matches(row, id)) running = limit(row.path("context_length"));
                    }
                    partial = !loaded.isArray() || count > ROW_LIMIT;
                } catch (Failure failed) {
                    if (!List.of("UNSUPPORTED", "RATE_LIMIT", "UNAVAILABLE", "INVALID").contains(failed.getMessage())) {
                        throw failed;
                    }
                    partial = true;
                } catch (IOException | tools.jackson.core.JacksonException unavailable) {
                    partial = true;
                }
                boolean embedding = false;
                boolean chat = false;
                var capabilities = new ArrayList<String>();
                for (var cap : caps) {
                    embedding |= "embedding".equals(cap.asString(""));
                    chat |= "completion".equals(cap.asString(""));
                    if ("vision".equals(cap.asString("")) && !capabilities.contains("Vision")) capabilities.add("Vision");
                    if ("tools".equals(cap.asString("")) && !capabilities.contains("Tools")) capabilities.add("Tools");
                }
                return new Result("OK", List.of(new Item(id, id, reported, running, null, embedding && !chat, capabilities)), null, partial);
            }
            boolean google = c.providerType() == ProviderType.GOOGLE;
            boolean anthropic = c.providerType() == ProviderType.ANTHROPIC;
            String path = ollama ? "/api/tags" : google ? "/v1beta/models" : "/v1/models";
            if (cursor != null && !google && !anthropic) return Result.error("UNSUPPORTED");
            JsonNode root = exchange(c, tenant, path, id, cursor, current, deadline);
            if (id != null) {
                Item item = item(root, google, false);
                if (!id.equals(item.id())) return Result.error("INVALID");
                return new Result("OK", List.of(item), null, false);
            }
            JsonNode rows = root.path(google || ollama ? "models" : "data");
            if (!rows.isArray()) return Result.error("INVALID");
            var result = new ArrayList<Item>();
            int count = 0;
            boolean skipped = false;
            for (var row : rows) {
                if (++count > ROW_LIMIT) break;
                try {
                    Item item = item(row, google, ollama);
                    if (c.allowsModel(item.id())) result.add(item);
                } catch (Failure malformed) {
                    skipped = true;
                }
            }
            boolean more = root.path("has_more").asBoolean(false);
            String next = google ? text(root, "nextPageToken") : anthropic && more ? text(root, "last_id") : null;
            if (skipped && result.isEmpty()) return Result.error("INVALID");
            boolean partial = skipped || count > ROW_LIMIT || more && next == null;
            if (next != null && (next.length() > 1024 || next.equals(cursor))) {
                next = null;
                partial = true;
            }
            return new Result("OK", result, next, partial);
        } catch (Failure failure) {
            return Result.error(failure.getMessage());
        } catch (java.io.InterruptedIOException | java.net.http.HttpTimeoutException timeout) {
            return Result.error("TIMEOUT");
        } catch (ai.evacortex.nyravio.net.BoundedBodyHandler.ResponseTooLargeException oversized) {
            return Result.error("TOO_LARGE");
        } catch (IOException unavailable) {
            return Result.error("NETWORK");
        } catch (RuntimeException invalid) {
            return Result.error("INVALID");
        }
    }

    private static Integer limit(JsonNode field) {
        return field.isIntegralNumber() && field.canConvertToInt() && field.intValue() > 0 ? field.intValue() : null;
    }

    private static String text(JsonNode row, String key) {
        var value = row.path(key);
        return value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    private static boolean matches(JsonNode row, String id) {
        return id.equals(text(row, "model")) || id.equals(text(row, "name"));
    }

    private static boolean validId(String id) {
        return id != null && id.length() <= 500 && id.matches("[a-zA-Z0-9_][-a-zA-Z0-9.:_]*(/[-a-zA-Z0-9_][-a-zA-Z0-9.:_]*)*");
    }

    private static Item item(JsonNode row, boolean google, boolean ollama) {
        String id = text(row, google || ollama ? "name" : "id");
        if (google && id != null && id.startsWith("models/")) id = id.substring(7);
        if (!validId(id)) throw new Failure("INVALID");
        String name = text(row, google ? "displayName" : "display_name");
        if (name == null || name.length() > 200) name = id;
        boolean embedding = false;
        boolean chat = false;
        if (google) {
            for (var operation : row.path("supportedGenerationMethods")) {
                chat |= "generateContent".equals(operation.asString(""));
                embedding |= "embedContent".equals(operation.asString(""));
            }
        }
        return new Item(id, name, limit(row.path(google ? "inputTokenLimit" : "max_input_tokens")), null,
                limit(row.path(google ? "outputTokenLimit" : "max_tokens")), embedding && !chat, List.of());
    }

    private JsonNode exchange(ProviderConnection c, String tenant, String path, String model, String cursor,
                              BooleanSupplier current, long deadline) throws IOException {
        boolean local = c.providerType() == ProviderType.LOCAL;
        URI uri = validator.validate(c.endpoint(path), local);
        if (uri.getRawUserInfo() != null || !uri.normalize().equals(uri)
                || !local && !"https".equals(uri.getScheme())) throw new Failure("UNAVAILABLE");
        boolean show = path.equals("/api/show");
        if (!show && !path.startsWith("/api/")) {
            uri = metadataUri(uri, c.providerType(), model, cursor);
        }
        var builder = HttpRequest.newBuilder(uri).timeout(LIMIT).header("Accept", "application/json");
        if (show) {
            String body = mapper.writeValueAsString(java.util.Map.of("model", model));
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        if (c.providerType() == ProviderType.ANTHROPIC) AnthropicAdapter.HEADERS.forEach(builder::header);
        var request = authenticate(builder.copy(), c, tenant);
        java.net.http.HttpResponse<String> response;
        try {
            response = transport.sendBoundedUntil(request, deadline, PAGE_BYTES, local, scheduler, ignored -> {});
        } finally {
            // A failed optional lookup may still return earlier metadata, so recheck on every exit.
            verifyAccess(c, tenant, current, builder, request);
        }
        if (response.statusCode() != 200) {
            throw new Failure(switch (response.statusCode()) {
                case 401 -> "UNAUTHORIZED";
                case 403 -> "FORBIDDEN";
                case 404, 405, 501 -> "UNSUPPORTED";
                case 429 -> "RATE_LIMIT";
                default -> "UNAVAILABLE";
            });
        }
        return mapper.readTree(response.body());
    }

    private void verifyAccess(ProviderConnection c, String tenant, BooleanSupplier current,
                              HttpRequest.Builder builder, HttpRequest request) {
        if (!current.getAsBoolean()) throw new Failure("CHANGED");
        if (c.managedCredential()) {
            try {
                if (!authenticate(builder, c, tenant).headers().equals(request.headers())) throw new Failure("CHANGED");
            } catch (Failure revoked) {
                throw new Failure("CHANGED");
            }
        }
    }

    // The authority and API root come exclusively from the validated registration.
    private static URI metadataUri(URI endpoint, ProviderType type, String id, String cursor) {
        URIBuilder builder = new URIBuilder(endpoint);
        if (id != null) {
            builder.appendPathSegments(id.split("/"));
        } else if (type == ProviderType.GOOGLE || type == ProviderType.ANTHROPIC) {
            boolean google = type == ProviderType.GOOGLE;
            builder.addParameter(google ? "pageSize" : "limit", "100");
            if (cursor != null) builder.addParameter(google ? "pageToken" : "after_id", cursor);
        }
        try {
            URI target = builder.build();
            if (!endpoint.getScheme().equals(target.getScheme())
                    || !endpoint.getRawAuthority().equals(target.getRawAuthority())
                    || !target.normalize().equals(target)) throw new Failure("INVALID");
            return target;
        } catch (URISyntaxException invalid) {
            throw new Failure("INVALID");
        }
    }

    private HttpRequest authenticate(HttpRequest.Builder builder, ProviderConnection c, String tenant) {
        try {
            auth.apply(builder, c, tenant, "model-discovery");
            CompletionService.applyCustomHeaders(builder, c);
            return builder.build();
        } catch (RuntimeException failed) {
            throw new Failure("CREDENTIAL");
        }
    }
}
