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
package ai.evacortex.nyravio.websearch;

public record WebSearchRequest(
        String query,
        int maxResults,
        String credential,
        String baseUrl,
        int timeoutSeconds,
        int maxContentLength,
        java.util.concurrent.ScheduledExecutorService scheduler,
        ai.evacortex.nyravio.llm.ExecutionControl control
) {
    WebSearchRequest(String query, int count, String credential, String url, int timeout, int length) {
        this(query, count, credential, url, timeout, length, null, null);
    }

    @Override public String toString() { return "WebSearchRequest[redacted]"; }

    java.net.http.HttpResponse<String> send(ai.evacortex.nyravio.net.SsrfSafeTransport transport,
            java.net.http.HttpRequest request, int limit, boolean local) throws Exception {
        var timeout = java.time.Duration.ofSeconds(timeoutSeconds);
        if (scheduler == null) return transport.sendBounded(request, timeout, limit);
        if (control != null) {
            if (!control.isActive()) throw new SearchFailure(SearchFailure.Kind.POLICY);
            var remaining = java.time.Duration.between(java.time.Instant.now(), control.deadline());
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            return transport.sendBoundedUntil(request, deadline, limit, local, scheduler,
                    abort -> { if (control != null) control.onCancel(abort); });
        } catch (java.io.IOException failure) {
            if (System.nanoTime() >= deadline) throw new SearchFailure(SearchFailure.Kind.TIMEOUT);
            throw failure;
        }
    }
}
