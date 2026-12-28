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

import java.util.concurrent.CompletableFuture;

public interface ToolDispatcher {

    /** Unknown operations may mutate shared state. Only explicitly independent reads can overlap. */
    default boolean canRunConcurrently(String toolName) { return false; }

    CompletableFuture<ToolCallResult> dispatch(
            AccumulatedToolCall call,
            ToolDispatchContext context);
}
