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

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Test metadata access without following links from the provider or sending a completion. */
@Service
record ProviderProbe(ProviderAuthenticator authenticator, OutboundEndpointValidator validator,
                     SsrfSafeTransport transport, ScheduledExecutorService deadlineScheduler,
                     ObjectMapper mapper) {
    private static final Duration LIMIT = Duration.ofSeconds(10);

    ConnectionTestResponse check(ProviderConnection conn, String tenant, String model, BooleanSupplier current) {
        var check = new Check(conn, model);
        boolean local = conn.providerType() == ProviderType.LOCAL;
        if (conn.baseUrl().contains("?") || conn.baseUrl().contains("#")) return check.unverified("CONFIGURATION");
        if (!conn.enabled()) return check.unverified("DISABLED");
        if (model != null && (!model.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,499}") || !conn.allowsModel(model))) {
            return check.result("MODEL_RESTRICTED", 0, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, FAILED);
        }
        var strategy = conn.authStrategy();
        if (strategy != AuthStrategy.NONE && !conn.managedCredential()
                && (conn.credential() == null || conn.credential().isBlank())) {
            return check.unverified("CREDENTIAL_UNAVAILABLE");
        }
        HttpRequest request;
        try {
            URI uri = validator.validate(check.url(), local);
            if (uri.getRawUserInfo() != null || uri.getFragment() != null || !uri.normalize().equals(uri)
                    || !local && !"https".equals(uri.getScheme())) return check.unverified("CONFIGURATION");
            request = prepare(conn, tenant, uri);
        } catch (RuntimeException invalid) {
            return check.unverified(conn.managedCredential() ? "CREDENTIAL_UNAVAILABLE" : "CONFIGURATION");
        }
        try {
            var response = transport.sendBoundedUntil(request, check.start + LIMIT.toNanos(), 8192,
                    local, deadlineScheduler, ignored -> {});
            if (!current.getAsBoolean()) return check.unverified("CHANGED");
            // A mounted secret may have rotated even when the catalogue did not change.
            if (conn.managedCredential() && !prepare(conn, tenant, request.uri()).headers().equals(request.headers())) {
                return check.unverified("CHANGED");
            }
            return check.interpret(response.statusCode(), response.body(), mapper);
        } catch (ai.evacortex.nyravio.net.BoundedBodyHandler.ResponseTooLargeException oversized) {
            return check.result("TOO_LARGE", 0, VERIFIED, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
        } catch (IOException failure) {
            boolean expired = failure instanceof java.io.InterruptedIOException
                    || failure instanceof java.net.http.HttpTimeoutException
                    || System.nanoTime() - check.start >= LIMIT.toNanos();
            return check.result(expired ? "TIMEOUT" : "NETWORK", 0,
                    failure instanceof java.net.ConnectException || failure instanceof java.net.UnknownHostException
                            ? FAILED : UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
        } catch (RuntimeException changed) {
            return check.unverified("CHANGED");
        }
    }

    private HttpRequest prepare(ProviderConnection conn, String tenant, URI uri) {
        var builder = HttpRequest.newBuilder(uri).timeout(LIMIT).GET().header("Accept", "application/json");
        if (conn.providerType() == ProviderType.ANTHROPIC) AnthropicAdapter.HEADERS.forEach(builder::header);
        authenticator.apply(builder, conn, tenant, "connection-test");
        CompletionService.applyCustomHeaders(builder, conn);
        return builder.build();
    }

    private static final class Check {
        private final long start = System.nanoTime();
        private final ProviderConnection conn;
        private final String model;
        private final boolean google;
        private final boolean anthropic;
        private final boolean official;

        Check(ProviderConnection conn, String model) {
            this.conn = conn;
            this.model = model;
            google = conn.providerType() == ProviderType.GOOGLE;
            anthropic = conn.providerType() == ProviderType.ANTHROPIC;
            official = switch (conn.providerType()) {
                case GOOGLE -> GoogleAdapter.nativeEndpoint(conn);
                case ANTHROPIC -> conn.hasHost("api.anthropic.com");
                case OPENAI_COMPATIBLE -> conn.hasHost("api.openai.com");
                case LOCAL -> false;
            };
        }

        String url() {
            String path = google ? "/v1beta/models" : "/v1/models";
            if (model != null) path += "/" + model;
            else if (google) path += "?pageSize=1";
            else if (anthropic) path += "?limit=1";
            return conn.endpoint(path);
        }

        ConnectionTestResponse unverified(String reason) {
            return result(reason, 0, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
        }

        ConnectionTestResponse interpret(int code, String body, ObjectMapper mapper) {
            JsonNode root;
            try {
                root = mapper.readTree(body);
            } catch (RuntimeException malformed) {
                root = null;
            }
            if (code != 200) {
                boolean missing = code == 404 && model != null && root != null && root.path("error").isObject()
                        && ("model_not_found".equals(root.at("/error/code").asString(""))
                        || "NOT_FOUND".equals(root.at("/error/status").asString(""))
                        || "not_found_error".equals(root.at("/error/type").asString("")));
                String reason = switch (code) {
                    case 401 -> "UNAUTHORIZED";
                    case 403 -> "FORBIDDEN";
                    case 404 -> missing ? "MODEL_UNAVAILABLE" : "UNSUPPORTED";
                    case 405, 501 -> "UNSUPPORTED";
                    case 429 -> "RATE_LIMITED";
                    default -> code >= 500 ? "SERVICE" : "UNEXPECTED";
                };
                return result(reason, code, VERIFIED, UNKNOWN, code == 401 ? FAILED : UNKNOWN,
                        code == 403 ? FAILED : UNKNOWN, missing ? FAILED : UNKNOWN);
            }
            if (!valid(root)) return result("INVALID_RESPONSE", code, VERIFIED, FAILED, UNKNOWN, UNKNOWN, UNKNOWN);
            // Compatible gateways may expose public discovery even with an invalid token.
            boolean authenticated = official && switch (conn.providerType()) {
                case GOOGLE -> conn.authStrategy() == AuthStrategy.CUSTOM_HEADER || conn.authStrategy() == AuthStrategy.BEARER_TOKEN;
                case ANTHROPIC -> conn.authStrategy() == AuthStrategy.CUSTOM_HEADER || conn.authStrategy() == AuthStrategy.BEARER_TOKEN;
                case OPENAI_COMPATIBLE -> conn.authStrategy() == AuthStrategy.BEARER_TOKEN;
                case LOCAL -> false;
            };
            boolean partial = !authenticated && (official || conn.authStrategy() != AuthStrategy.NONE);
            return result(partial ? "AUTH_UNKNOWN" : "OK", code, VERIFIED, VERIFIED,
                    authenticated ? VERIFIED : UNKNOWN, VERIFIED, VERIFIED);
        }

        private boolean valid(JsonNode root) {
            if (root == null || !root.isObject() || root.has("error")) return false;
            if (model != null) return validModel(root)
                    && (google ? "models/" + model : model).equals(root.path(google ? "name" : "id").asString(""));
            var entries = root.path(google ? "models" : "data");
            if (!entries.isArray()) return false;
            if (anthropic && !root.path("has_more").isBoolean()) return false;
            if (!google && !anthropic && !"list".equals(root.path("object").asString(""))) return false;
            for (var entry : entries) if (!validModel(entry)) return false;
            return true;
        }

        private boolean validModel(JsonNode entry) {
            if (google) return entry.path("name").isString() && entry.path("name").asString().matches("models/.+");
            return entry.path("id").isString() && !entry.path("id").asString().isBlank()
                    && "model".equals(entry.path(anthropic ? "type" : "object").asString(""));
        }

        ConnectionTestResponse result(String reason, int code, ConnectionTestResponse.State network,
                ConnectionTestResponse.State protocol, ConnectionTestResponse.State auth,
                ConnectionTestResponse.State permission, ConnectionTestResponse.State availability) {
            boolean success = reason.equals("OK");
            return new ConnectionTestResponse(success, code, (System.nanoTime() - start) / 1_000_000,
                    success ? null : "Metadata check incomplete", network, protocol,
                    !official && conn.authStrategy() == AuthStrategy.NONE && code != 401 ? NOT_APPLICABLE : auth,
                    permission, model == null ? NOT_APPLICABLE : availability, UNKNOWN,
                    model == null ? "LIST_MODELS" : "GET_MODEL", reason);
        }
    }
}
