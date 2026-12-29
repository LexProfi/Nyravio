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

import ai.evacortex.nyravio.model.ModelCapability;
import java.util.List;
import java.util.Set;

/** Describes the adapter's wire format. Endpoint-specific support still needs verification. */
record ProtocolOption(ModelCapability flag, String label, String hint, boolean compatibility,
                      Set<ProviderType> protocols) {
    private static final Set<ProviderType> CHAT = Set.of(ProviderType.OPENAI_COMPATIBLE);
    static final List<ProtocolOption> OPTIONS = List.of(
            new ProtocolOption(ModelCapability.DEVELOPER_INSTRUCTIONS, "Developer instructions",
                    "Send system instructions as developer messages when the endpoint requires this role.",
                    false, CHAT),
            new ProtocolOption(ModelCapability.COMPLETION_TOKEN_LIMIT, "Use max_completion_tokens",
                    "Enable for gateways requiring this field instead of max_tokens. The official OpenAI endpoint already uses it.",
                    true, CHAT),
            new ProtocolOption(ModelCapability.ADAPTIVE_THINKING, "Adaptive thinking",
                    "Let the service allocate reasoning tokens instead of sending a fixed budget. Sampling controls are omitted.",
                    false, Set.of(ProviderType.ANTHROPIC)),
            new ProtocolOption(ModelCapability.STRUCTURED_OUTPUT_WITH_TOOLS, "JSON output with tools",
                    "Enable only when the endpoint supports JSON generation alongside function declarations.",
                    false, Set.of(ProviderType.GOOGLE)),
            new ProtocolOption(ModelCapability.THINKING_LEVEL, "Use provider default thinking level",
                    "For level-based models, omit the numeric thinking budget. The service chooses the level.",
                    false, Set.of(ProviderType.GOOGLE)),
            new ProtocolOption(ModelCapability.MULTIMODAL_TOOL_RESULTS, "Multimodal tool results",
                    "Send supported media parts with function responses when the model accepts them. Otherwise leave off for text.",
                    false, Set.of(ProviderType.GOOGLE)),
            new ProtocolOption(ModelCapability.LOCAL_STREAM_USAGE, "Request streaming usage",
                    "Ask for token counts in streamed responses. Enable only for servers supporting stream_options.include_usage.",
                    true, Set.of(ProviderType.LOCAL)),
            new ProtocolOption(ModelCapability.LOCAL_TOP_K, "Allow top_k sampling",
                    "Send top_k when configured and supported by the local server. Omit sampling takes precedence.",
                    true, Set.of(ProviderType.LOCAL)),
            new ProtocolOption(ModelCapability.RESTRICTED_SAMPLING, "Omit sampling controls",
                    "Leave sampling to the service if the endpoint rejects temperature or other sampling parameters.",
                    true, Set.of(ProviderType.values())));

    static void validate(ProviderType protocol, Set<ModelCapability> flags) {
        for (var option : OPTIONS) {
            if (flags.contains(option.flag) && !option.protocols.contains(protocol)) {
                throw new IllegalArgumentException(option.label + " is incompatible with " + protocol);
            }
        }
    }
}
