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

import java.util.Optional;

public interface PipelineStage {

    int priority();

    ChatCompletionRequest preDispatch(ChatCompletionRequest request,
                                      ProviderRoute route);

    /** Fail closed when a mandatory context or safety stage fails. */
    default boolean required() { return false; }

    /** Final validation before each provider dispatch, including tool continuations. */
    default ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request,
                                                     ProviderRoute route) { return request; }

    default Optional<StreamEvent> perChunk(StreamEvent event) {
        return Optional.of(event);
    }
}
