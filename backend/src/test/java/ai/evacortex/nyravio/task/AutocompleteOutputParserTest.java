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

class AutocompleteOutputParserTest {

    @Test
    void plainTextReturned() {
        assertThat(AutocompleteOutputParser.parse("and then we"))
                .isEqualTo("and then we");
    }

    @Test
    void leadingWhitespaceStripped() {
        assertThat(AutocompleteOutputParser.parse("  and then"))
                .isEqualTo("and then");
    }

    @Test
    void trailingWhitespaceStripped() {
        assertThat(AutocompleteOutputParser.parse("and then  "))
                .isEqualTo("and then");
    }

    @Test
    void nullReturnsNull() {
        assertThat(AutocompleteOutputParser.parse(null)).isNull();
    }

    @Test
    void blankReturnsNull() {
        assertThat(AutocompleteOutputParser.parse("   ")).isNull();
    }

    @Test
    void longOutputCapped() {
        String longText = "A".repeat(3000);
        String result = AutocompleteOutputParser.parse(longText);
        assertThat(result).hasSize(AutocompleteOutputParser.MAX_OUTPUT_LENGTH);
    }

    @Test
    void exactMaxLengthNotTruncated() {
        String exactLength = "B".repeat(
                AutocompleteOutputParser.MAX_OUTPUT_LENGTH);
        assertThat(AutocompleteOutputParser.parse(exactLength))
                .hasSize(AutocompleteOutputParser.MAX_OUTPUT_LENGTH);
    }
}
