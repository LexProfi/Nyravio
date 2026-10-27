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

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class FollowUpOutputParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesValidJsonArray() {
        String raw = """
                {"questions": ["What are the benefits?", "How does it work?"]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly(
                "What are the benefits?", "How does it work?");
    }

    @Test
    void capsAtThreeQuestions() {
        String raw = """
                {"questions": ["Q1?", "Q2?", "Q3?", "Q4?", "Q5?"]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).hasSize(3);
        assertThat(result).containsExactly("Q1?", "Q2?", "Q3?");
    }

    @Test
    void filtersBlankEntries() {
        String raw = """
                {"questions": ["Valid?", "", "  ", "Also valid?"]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Valid?", "Also valid?");
    }

    @Test
    void returnsEmptyOnMalformedJson() {
        String raw = "not json at all";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void returnsEmptyOnNullInput() {
        List<String> result = FollowUpOutputParser.parse(null, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void returnsEmptyOnBlankInput() {
        List<String> result = FollowUpOutputParser.parse("   ", objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void dropsOverlyLongQuestions() {
        String longQuestion = "A".repeat(150) + "?";
        String raw = """
                {"questions": ["%s", "Short?"]}""".formatted(longQuestion);
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Short?");
    }

    @Test
    void returnsEmptyWhenQuestionsFieldMissing() {
        String raw = """
                {"title": "Not what we expect"}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void returnsEmptyWhenQuestionsIsNotArray() {
        String raw = """
                {"questions": "single string"}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void skipsNonStringElements() {
        String raw = """
                {"questions": ["Valid?", 42, true, "Also valid?"]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Valid?", "Also valid?");
    }

    @Test
    void stripsWhitespace() {
        String raw = """
                {"questions": ["  Padded question?  "]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Padded question?");
    }

    @Test
    void returnsEmptyForEmptyArray() {
        String raw = """
                {"questions": []}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void parsesMarkdownFencedJson() {
        String raw = """
                ```json
                {"questions": ["Fenced question?"]}
                ```""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Fenced question?");
    }

    @Test
    void parsesMarkdownFenceWithoutLanguageTag() {
        String raw = """
                ```
                {"questions": ["No lang tag?"]}
                ```""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("No lang tag?");
    }

    @Test
    void parsesBareJsonArray() {
        String raw = """
                ["Bare question 1?", "Bare question 2?"]""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly(
                "Bare question 1?", "Bare question 2?");
    }

    @Test
    void exactBoundaryLengthAccepted() {
        String exactLength = "A".repeat(
                FollowUpOutputParser.MAX_QUESTION_LENGTH);
        String raw = """
                {"questions": ["%s"]}""".formatted(exactLength);
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).hasSize(1);
        assertThat(result.getFirst()).hasSize(
                FollowUpOutputParser.MAX_QUESTION_LENGTH);
    }

    @Test
    void overBoundaryLengthDropped() {
        String overLength = "A".repeat(
                FollowUpOutputParser.MAX_QUESTION_LENGTH + 1);
        String raw = """
                {"questions": ["%s"]}""".formatted(overLength);
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).isEmpty();
    }

    @Test
    void skipsNullElements() {
        String raw = """
                {"questions": ["Valid?", null, "Also valid?"]}""";
        List<String> result = FollowUpOutputParser.parse(raw, objectMapper);
        assertThat(result).containsExactly("Valid?", "Also valid?");
    }
}
