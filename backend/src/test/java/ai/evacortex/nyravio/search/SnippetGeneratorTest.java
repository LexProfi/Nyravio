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
package ai.evacortex.nyravio.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SnippetGeneratorTest {
    private final SnippetGenerator generator = new SnippetGenerator();

    @Test
    void matchFoundWindowCenteredOnFirstTerm() {
        String longContent = "a".repeat(100) + " keyword " + "b".repeat(150);
        String msg = longContent;

        String snippet = generator.generate(msg, "keyword", 200);

        assertThat(snippet).contains("keyword");
        assertThat(snippet.length()).isLessThanOrEqualTo(202);
    }

    @Test
    void ellipsisPrefixWhenNotAtStart() {
        String longContent = "a".repeat(150) + " keyword " + "b".repeat(150);
        String msg = longContent;

        String snippet = generator.generate(msg, "keyword", 200);

        assertThat(snippet).startsWith("\u2026");
    }

    @Test
    void ellipsisSuffixWhenNotAtEnd() {
        String longContent = "a".repeat(50) + " keyword " + "b".repeat(300);
        String msg = longContent;

        String snippet = generator.generate(msg, "keyword", 200);

        assertThat(snippet).endsWith("\u2026");
    }

    @Test
    void shortMessageNoEllipsis() {
        String msg = "short message keyword here";

        String snippet = generator.generate(msg, "keyword", 200);

        assertThat(snippet).isEqualTo("short message keyword here");
        assertThat(snippet).doesNotContain("\u2026");
    }

    @Test
    void noMatchFallbackToFirstMessage() {
        String msg = "this has no matching terms at all";

        String snippet = generator.generate(msg, "zzzzz", 200);

        assertThat(snippet).isEqualTo("this has no matching terms at all");
    }

    @Test
    void blankOrMissingPreviewIsEmpty() {
        assertThat(generator.generate("  ", "term", 200)).isEmpty();
        assertThat(generator.generate(null, "term", 200)).isEmpty();
    }

    @Test
    void multiTermQueryNoMatchesFallsBack() {
        String msg = "This message has no matching words";

        String snippet = generator.generate(msg, "alpha beta gamma", 200);

        assertThat(snippet).isEqualTo("This message has no matching words");
    }
}
