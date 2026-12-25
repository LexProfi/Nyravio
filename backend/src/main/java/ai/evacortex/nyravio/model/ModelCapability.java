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
package ai.evacortex.nyravio.model;

public enum ModelCapability {
    TEXT_INPUT,
    TEXT_OUTPUT,
    STREAMING,
    VISION_INPUT,
    AUDIO_INPUT,
    AUDIO_OUTPUT,
    FUNCTION_CALLING,
    PARALLEL_FUNCTION_CALLING,
    STRUCTURED_OUTPUT_JSON,
    STRUCTURED_OUTPUT_SCHEMA,
    REASONING_TRACE,
    DEVELOPER_INSTRUCTIONS,
    COMPLETION_TOKEN_LIMIT,
    RESTRICTED_SAMPLING,
    LOCAL_TOP_K,
    ADAPTIVE_THINKING,
    MULTIMODAL_TOOL_RESULTS,
    THINKING_LEVEL,
    LONG_CONTEXT,
    WEB_SEARCH,
    CODE_INTERPRETER,
    IMAGE_GENERATION
}
