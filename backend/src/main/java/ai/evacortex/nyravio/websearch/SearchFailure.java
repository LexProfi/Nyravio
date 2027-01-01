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

/** Safe, finite outcomes for search checks and model calls. */
public final class SearchFailure extends RuntimeException {
    public enum Kind { UNAVAILABLE, AUTHORIZATION, TIMEOUT, RATE_LIMIT, POLICY, SOURCE_LIMIT, SEARXNG_FORBIDDEN, INVALID_RESPONSE }

    private final Kind kind;

    public SearchFailure(Kind kind) {
        super(switch (kind) {
            case AUTHORIZATION -> "Web search could not authenticate.";
            case TIMEOUT -> "Web search timed out.";
            case RATE_LIMIT -> "Web search reached its rate limit.";
            case SOURCE_LIMIT -> "Web search reached the source budget.";
            case SEARXNG_FORBIDDEN -> "The search service refused the request.";
            case POLICY -> "Web search is blocked by policy.";
            case INVALID_RESPONSE -> "Web search returned an invalid response.";
            case UNAVAILABLE -> "Web search is unavailable.";
        });
        this.kind = kind;
    }

    public Kind kind() { return kind; }

    static void checkStatus(int status) {
        if (status >= 200 && status < 300) return;
        throw new SearchFailure(switch (status) {
            case 401, 403 -> Kind.AUTHORIZATION;
            case 408, 504 -> Kind.TIMEOUT;
            case 429, 432, 433 -> Kind.RATE_LIMIT;
            default -> Kind.UNAVAILABLE;
        });
    }

    static SearchFailure classify(Exception error) {
        if (error instanceof SearchFailure failure) return failure;
        if (error instanceof InterruptedException) Thread.currentThread().interrupt();
        if (error instanceof java.net.http.HttpTimeoutException
                || error instanceof java.net.SocketTimeoutException
                || error instanceof java.util.concurrent.TimeoutException) return new SearchFailure(Kind.TIMEOUT);
        if (error instanceof tools.jackson.core.JacksonException) return new SearchFailure(Kind.INVALID_RESPONSE);
        if (error instanceof IllegalArgumentException) return new SearchFailure(Kind.POLICY);
        return new SearchFailure(Kind.UNAVAILABLE);
    }
}
