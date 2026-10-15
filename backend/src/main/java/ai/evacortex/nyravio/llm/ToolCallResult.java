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
 * Typed result of a tool call dispatch. Every outcome is encoded
 * as a value — the framework never lets a tool's failure escape
 * as an exception across the dispatch boundary.
 */
public sealed interface ToolCallResult {

    String toolCallId();

    String toolName();

    record Success(String toolCallId, String toolName,
                   String content) implements ToolCallResult {}

    record Failure(String toolCallId, String toolName,
                   String errorMessage) implements ToolCallResult {}
}
