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

/**
 * Result of a connection test against an LLM provider endpoint.
 */
public record ConnectionTestResponse(
        boolean success,
        int statusCode,
        long responseTimeMs,
        String error
) {

    public static ConnectionTestResponse success(int statusCode, long responseTimeMs) {
        return new ConnectionTestResponse(true, statusCode, responseTimeMs, null);
    }

    public static ConnectionTestResponse failure(String error, long responseTimeMs) {
        return new ConnectionTestResponse(false, 0, responseTimeMs, error);
    }
}
