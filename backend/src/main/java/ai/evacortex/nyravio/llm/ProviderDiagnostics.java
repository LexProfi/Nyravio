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

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.Locale;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Only closed categories and validated identifiers may cross the provider boundary. */
final class ProviderDiagnostics {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final java.util.Map<Integer, String> MESSAGES = java.util.Map.of(
            400, "Provider rejected the request. Check the model and tool configuration.",
            401, "Authentication failed — check your API key",
            402, "Insufficient credits or payment required",
            403, "Access denied by the model provider",
            404, "Model or endpoint not found at the provider",
            429, "Rate limit exceeded — please wait and try again");
    private static final String UNAVAILABLE = "Model provider is temporarily unavailable";

    private ProviderDiagnostics() {}

    static String message(int status) {
        if (status >= 500 && status < 600) return UNAVAILABLE;
        return MESSAGES.getOrDefault(status, "Model provider returned HTTP " + status);
    }

    static boolean isHttpMessage(String detail) {
        return detail != null && (MESSAGES.containsValue(detail) || UNAVAILABLE.equals(detail)
                || detail.matches("Model provider returned HTTP [45][0-9]{2}"));
    }

    static String category(StreamEvent.FinishEvent event) {
        if (event.failure() != null) return event.failure().name();
        return switch (event.errorDetail()) {
            case "Provider stream idle timeout", "Provider first response timed out" -> "timeout";
            case "Stream interrupted" -> "stream_interrupted";
            case "Invalid or incomplete provider response" -> "malformed_response";
            case "A required pipeline stage failed" -> "validation";
            case "Provider endpoint is not reachable" -> "endpoint";
            case null, default -> "provider_error";
        };
    }

    static String rejection(int status, InputStream body) {
        if (status != 400 || body == null) return switch (status) {
            case 400 -> "invalid_request";
            case 401 -> "authentication";
            case 403 -> "permission";
            case 404 -> "not_found";
            case 429 -> "rate_limit";
            default -> status >= 500 ? "service" : "rejected";
        };
        try {
            var error = JSON.readTree(body.readNBytes(8192)).path("error");
            String text = error.path("message").asString("").toLowerCase(Locale.ROOT);
            if (text.contains("different conversation") || text.contains("prefix_binding_mismatch")
                    || text.contains("prefix mismatch")) return "thinking_prefix";
            if (text.contains("signature")) return "signature";
            if (text.contains("thinking")) return "thinking";
            if (text.contains("tool_result")) return "tool_result";
            if (text.contains("tool_use")) return "tool_use";
            if (text.contains("system")) return "system";
            if (text.contains("context") || text.contains("too long")) return "context";
            if (text.contains("parameter")) return "parameter";
        } catch (IOException | RuntimeException ignored) {
            // Error bodies can be missing, oversized or non-JSON. Never retain parser diagnostics.
        }
        return "invalid_request";
    }

    static void record(ProviderRoute route, ChatCompletionRequest request, HttpResponse<?> response,
                       String stage, String category) {
        if (route == null || route.connection() == null) return;
        String model = request.auxiliaryFields() == null ? null :
                request.auxiliaryFields().get(PipelineRequestKeys.RESOLVED_MODEL_ID);
        String id = response == null || response.headers() == null ? "" :
                response.headers().firstValue("request-id").or(() -> response.headers().firstValue("x-request-id")).orElse("");
        var state = route.continuation();
        LoggerFactory.getLogger(ProviderDiagnostics.class).warn(
                "Provider failure provider={} registration={} status={} stage={} round={} request={} category={} thinking={}",
                route.connection().providerType(),
                model != null && model.matches("[0-9a-fA-F-]{36}") ? model : "-",
                response == null ? 0 : response.statusCode(), stage, state == null ? 0 : state.round(),
                id.matches("req_[a-zA-Z0-9]{12,64}|[0-9a-fA-F-]{36}") ? id : "-", category,
                state != null && state.hasThinking());
    }
}
