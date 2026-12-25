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
 * Server-resolved prompt and model inputs exchanged by pipeline stages via
 * {@link ChatCompletionRequest#auxiliaryFields()}. These keys are not client options.
 */
public final class PipelineRequestKeys {
    public static final String BACKGROUND_TASK = "nyravio.background_task";
    public static final String THREAD_PROMPT = "nyravio.verified_thread_prompt";
    public static final String MODEL_PROMPT = "nyravio.resolved_model_prompt";
    public static final String RESOLVED_MODEL_ID = "nyravio.resolved_model_id";
    public static final String MODEL_OUTPUT_LIMIT = "nyravio.model_output_limit";
    public static final String MODEL_SUPPORTS_TOOLS = "nyravio.model_supports_tools";
    public static final String DISPATCH_CONTEXT_WINDOW = "nyravio.dispatch_context_window";

    public static final String WORKSPACE_RESULT_PREFIX = "nyravio.lookup.";
    public static final String CONVERSATION_HIT = "nyravio.verified_conversation_hit";
    public static final String MODEL_CAPABILITIES = "nyravio.model_capabilities";

    private PipelineRequestKeys() {}
}
