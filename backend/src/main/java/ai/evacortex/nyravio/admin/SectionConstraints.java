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
package ai.evacortex.nyravio.admin;

import ai.evacortex.nyravio.imagegen.ImageGenerationConfig;
import ai.evacortex.nyravio.memory.MemoryModuleConfigResolver;
import ai.evacortex.nyravio.stt.SpeechToTextConfig;
import ai.evacortex.nyravio.task.BackgroundTaskConfig;
import ai.evacortex.nyravio.websearch.WebSearchConfig;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
final class SectionConstraints {
    SectionConstraints(AdminConfigValidationRegistry registry, AdminConfigDefaultsRegistry defaults, ObjectMapper json) {
        defaults.register("web_search", () -> json.valueToTree(WebSearchConfig.defaults()));
        defaults.register("image_generation", () -> json.valueToTree(ImageGenerationConfig.defaults()));
        defaults.register("speech_to_text", () -> json.valueToTree(SpeechToTextConfig.defaults()));
        defaults.register("personal-memory", () -> json.valueToTree(MemoryModuleConfigResolver.defaults()));
        defaults.register("background-tasks", () -> json.valueToTree(BackgroundTaskConfig.defaults()));
        range(registry, "web_search", 1, 20, "resultCount");
        range(registry, "web_search", 1, 60, "timeoutSeconds");
        range(registry, "web_search", 1, 1000, "maxQueryLength");
        range(registry, "web_search", 1, 5000, "maxContentLength");
        range(registry, "image_generation", 0, Integer.MAX_VALUE, "dailyQuotaPerTenant", "hourlyLimitPerUser");
        range(registry, "image_generation", 1, 10, "maxImagesPerRequest");
        range(registry, "image_generation", 1, 300, "callTimeoutSeconds");
        range(registry, "image_generation", 1, 120, "downloadTimeoutSeconds");
        range(registry, "speech_to_text", 1, 600, "maxDurationSeconds");
        range(registry, "speech_to_text", 1, 100, "maxFileSizeMb");
        range(registry, "speech_to_text", 1, 300, "callTimeoutSeconds");
        range(registry, "personal-tool-servers", 1, 100, "maxServersPerUser");
        range(registry, "personal-memory", 1, 10000, "maxFactsPerUser");
        range(registry, "personal-memory", 1, 100, "topKRetrieval");
        range(registry, "personal-memory", 0, 1, "minRelevanceScore");
        range(registry, "background-tasks", 1, 4096, "titleMaxOutputTokens", "followUpSuggestionMaxOutputTokens",
                "autocompleteMaxOutputTokens", "defaultMaxOutputTokens");
        range(registry, "background-tasks", 1, 120, "syncTimeoutSeconds");
        range(registry, "background-tasks", -1, Integer.MAX_VALUE, "autocompleteMaxInputLength");
    }

    private static void range(AdminConfigValidationRegistry registry, String key, int min, int max, String... names) {
        registry.register(key, (ignored, body) -> {
            if (!body.isObject()) return Optional.of("Expected a settings object");
            for (String name : names) {
                var node = body.get(name);
                if (node == null) continue;
                boolean decimal = "minRelevanceScore".equals(name);
                if (!(decimal ? node.isNumber() : node.isIntegralNumber() && node.canConvertToInt())
                        || !Double.isFinite(node.doubleValue()) || node.doubleValue() < min || node.doubleValue() > max) {
                    return Optional.of(name + " must be " + (decimal ? "a number" : "an integer")
                            + " between " + min + " and " + max);
                }
            }
            return Optional.empty();
        });
    }
}
