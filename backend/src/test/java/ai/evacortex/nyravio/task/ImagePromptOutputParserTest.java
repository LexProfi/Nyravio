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
package ai.evacortex.nyravio.task;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ImagePromptOutputParserTest {

    @Test
    void plainTextReturned() {
        assertThat(ImagePromptOutputParser.parse("A sunset over mountains"))
                .isEqualTo("A sunset over mountains");
    }

    @Test
    void surroundingDoubleQuotesStripped() {
        assertThat(ImagePromptOutputParser.parse("\"A sunset over mountains\""))
                .isEqualTo("A sunset over mountains");
    }

    @Test
    void surroundingSingleQuotesStripped() {
        assertThat(ImagePromptOutputParser.parse("'A vibrant landscape'"))
                .isEqualTo("A vibrant landscape");
    }

    @Test
    void markdownFencesStripped() {
        String fenced = "```\nA sunset over mountains\n```";
        assertThat(ImagePromptOutputParser.parse(fenced))
                .isEqualTo("A sunset over mountains");
    }

    @Test
    void markdownFencesWithLanguageStripped() {
        String fenced = "```text\nA golden hour landscape\n```";
        assertThat(ImagePromptOutputParser.parse(fenced))
                .isEqualTo("A golden hour landscape");
    }

    @Test
    void whitespaceStripped() {
        assertThat(ImagePromptOutputParser.parse("  A sunset  "))
                .isEqualTo("A sunset");
    }

    @Test
    void nullReturnsNull() {
        assertThat(ImagePromptOutputParser.parse(null)).isNull();
    }

    @Test
    void blankReturnsNull() {
        assertThat(ImagePromptOutputParser.parse("   ")).isNull();
    }

    @Test
    void longOutputCapped() {
        String longText = "A".repeat(3000);
        String result = ImagePromptOutputParser.parse(longText);
        assertThat(result).hasSize(ImagePromptOutputParser.MAX_OUTPUT_LENGTH);
    }

    @Test
    void emptyAfterStrippingQuotesReturnsNull() {
        assertThat(ImagePromptOutputParser.parse("\"\"")).isNull();
    }
}
