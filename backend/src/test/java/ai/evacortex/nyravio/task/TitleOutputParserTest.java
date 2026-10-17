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
import tools.jackson.databind.ObjectMapper;

class TitleOutputParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void validJsonWithTitleField() {
        String result = TitleOutputParser.parse(
                "{\"title\": \"Meeting Notes Summary\"}", objectMapper);

        assertThat(result).isEqualTo("Meeting Notes Summary");
    }

    @Test
    void jsonWithExtraFields() {
        String result = TitleOutputParser.parse(
                "{\"title\": \"Project planning\", \"confidence\": 0.9}",
                objectMapper);

        assertThat(result).isEqualTo("Project planning");
    }

    @Test
    void malformedJsonFallsBackToPlainText() {
        String result = TitleOutputParser.parse(
                "{invalid json}", objectMapper);

        assertThat(result).isEqualTo("{invalid json}");
    }

    @Test
    void stripsSurroundingDoubleQuotes() {
        String result = TitleOutputParser.parse(
                "\"Meeting Notes Summary\"", objectMapper);

        assertThat(result).isEqualTo("Meeting Notes Summary");
    }

    @Test
    void stripsSurroundingSingleQuotes() {
        String result = TitleOutputParser.parse(
                "'Meeting Notes Summary'", objectMapper);

        assertThat(result).isEqualTo("Meeting Notes Summary");
    }

    @Test
    void stripsTrailingPunctuation() {
        String result = TitleOutputParser.parse(
                "Meeting Notes Summary.", objectMapper);

        assertThat(result).isEqualTo("Meeting Notes Summary");
    }

    @Test
    void stripsMultipleTrailingPunctuation() {
        String result = TitleOutputParser.parse(
                "Meeting Notes Summary...", objectMapper);

        assertThat(result).isEqualTo("Meeting Notes Summary");
    }

    @Test
    void capitalizesFirstLetter() {
        String result = TitleOutputParser.parse(
                "meeting notes summary", objectMapper);

        assertThat(result).isEqualTo("Meeting notes summary");
    }

    @Test
    void truncatesTo100Chars() {
        String longText = "A".repeat(150);

        String result = TitleOutputParser.parse(longText, objectMapper);

        assertThat(result).hasSize(TitleOutputParser.TITLE_MAX_LENGTH);
    }

    @Test
    void emptyInputReturnsNull() {
        assertThat(TitleOutputParser.parse("", objectMapper)).isNull();
    }

    @Test
    void nullInputReturnsNull() {
        assertThat(TitleOutputParser.parse(null, objectMapper)).isNull();
    }

    @Test
    void whitespaceOnlyReturnsNull() {
        assertThat(TitleOutputParser.parse("   ", objectMapper)).isNull();
    }

    @Test
    void jsonWithEmptyTitleReturnsNull() {
        String result = TitleOutputParser.parse(
                "{\"title\": \"\"}", objectMapper);

        assertThat(result).isNull();
    }

    @Test
    void jsonWithoutTitleFieldFallsBackToRawText() {
        String result = TitleOutputParser.parse(
                "{\"summary\": \"text\"}", objectMapper);

        assertThat(result).isEqualTo("{\"summary\": \"text\"}");
    }

    @Test
    void plainTextPreservedAsIs() {
        String result = TitleOutputParser.parse(
                "Simple clean title", objectMapper);

        assertThat(result).isEqualTo("Simple clean title");
    }

    @Test
    void stripsEmoji() {
        String result = TitleOutputParser.parse(
                "\uD83D\uDE00 Happy meeting notes", objectMapper);

        assertThat(result).doesNotContain("\uD83D\uDE00");
        assertThat(result).isEqualTo("Happy meeting notes");
    }

    @Test
    void jsonTitleWithTrailingPunctuationCleaned() {
        String result = TitleOutputParser.parse(
                "{\"title\": \"Meeting notes.\"}", objectMapper);

        assertThat(result).isEqualTo("Meeting notes");
    }

    @Test
    void whitespaceSurroundingInputTrimmed() {
        String result = TitleOutputParser.parse(
                "  Project discussion  ", objectMapper);

        assertThat(result).isEqualTo("Project discussion");
    }

    @Test
    void jsonWithNonStringTitleFallsBackToRawText() {
        String result = TitleOutputParser.parse(
                "{\"title\": 42}", objectMapper);

        assertThat(result).isEqualTo("{\"title\": 42}");
    }
}
