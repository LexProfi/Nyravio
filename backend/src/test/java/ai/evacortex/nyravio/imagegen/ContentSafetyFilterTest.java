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
package ai.evacortex.nyravio.imagegen;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ContentSafetyFilterTest {

    private final ContentSafetyFilter filter = new ContentSafetyFilter();

    @Test
    void allowsCleanPrompt() {
        ImageGenerationConfig config = configWith(true, List.of("violence"));
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("A beautiful sunset over the ocean", config);
        assertThat(result.allowed()).isTrue();
        assertThat(result.reason()).isNull();
    }

    @Test
    void rejectsBlockedTerm() {
        ImageGenerationConfig config =
                configWith(true, List.of("violence", "gore"));
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("A scene with violence", config);
        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("content safety policy");
    }

    @Test
    void blocklistMatchIsCaseInsensitive() {
        ImageGenerationConfig config =
                configWith(true, List.of("Violence"));
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("a scene with VIOLENCE", config);
        assertThat(result.allowed()).isFalse();
    }

    @Test
    void allowsWhenSafetyDisabled() {
        ImageGenerationConfig config =
                configWith(false, List.of("violence"));
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("A scene with violence", config);
        assertThat(result.allowed()).isTrue();
    }

    @Test
    void rejectsBlankPrompt() {
        ImageGenerationConfig config = configWith(true, List.of());
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("  ", config);
        assertThat(result.allowed()).isFalse();
        assertThat(result.reason()).contains("empty");
    }

    @Test
    void rejectsNullPrompt() {
        ImageGenerationConfig config = configWith(true, List.of());
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt(null, config);
        assertThat(result.allowed()).isFalse();
    }

    @Test
    void allowsWhenBlocklistEmpty() {
        ImageGenerationConfig config = configWith(true, List.of());
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("anything goes here", config);
        assertThat(result.allowed()).isTrue();
    }

    @Test
    void skipsNullBlocklistEntries() {
        ImageGenerationConfig config =
                configWith(true, List.of("bad"));
        ContentSafetyFilter.FilterResult result =
                filter.checkPrompt("a good prompt", config);
        assertThat(result.allowed()).isTrue();
    }

    private static ImageGenerationConfig configWith(
            boolean safetyEnabled, List<String> blocklist) {
        return new ImageGenerationConfig(
                true, "openai", 100, 20,
                safetyEnabled, blocklist, 4,
                List.of("1024x1024"), "1024x1024",
                "standard", "natural", 60, 30, "", "", "", "png");
    }
}
