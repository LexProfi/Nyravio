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

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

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
    STRUCTURED_OUTPUT_WITH_TOOLS,
    REASONING_TRACE,
    DEVELOPER_INSTRUCTIONS,
    COMPLETION_TOKEN_LIMIT,
    RESTRICTED_SAMPLING,
    LOCAL_TOP_K,
    LOCAL_STREAM_USAGE,
    ADAPTIVE_THINKING,
    MULTIMODAL_TOOL_RESULTS,
    THINKING_LEVEL,
    LONG_CONTEXT,
    WEB_SEARCH,
    CODE_INTERPRETER,
    IMAGE_GENERATION;

    private static final Map<String, ModelCapability> KNOWN = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Enum::name, value -> value));

    /** Unknown flags remain in storage, but cannot grant a capability. */
    public static Set<ModelCapability> parse(String stored) {
        if (stored == null || stored.isBlank() || stored.stripLeading().startsWith("{")) return Set.of();
        var flags = EnumSet.noneOf(ModelCapability.class);
        for (String value : stored.split(",")) {
            var flag = KNOWN.get(value.strip().toUpperCase(Locale.ROOT));
            if (flag != null) flags.add(flag);
        }
        return Set.copyOf(flags);
    }

    public static boolean allowsTools(Set<ModelCapability> flags) {
        return flags.contains(FUNCTION_CALLING) || flags.contains(PARALLEL_FUNCTION_CALLING);
    }
}
