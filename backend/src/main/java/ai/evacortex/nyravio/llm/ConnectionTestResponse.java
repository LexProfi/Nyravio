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

/** Evidence for one metadata request. No probe performs inference. */
public record ConnectionTestResponse(
        boolean success, int statusCode, long responseTimeMs, String error,
        State reachability, State protocol, State authentication, State permission,
        State model, State generation, String operation, String reason) {
    public enum State { VERIFIED, FAILED, UNKNOWN, NOT_APPLICABLE }
}
