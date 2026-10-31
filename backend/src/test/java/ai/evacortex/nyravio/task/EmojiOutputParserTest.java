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

class EmojiOutputParserTest {

    @Test
    void singleEmojiReturned() {
        assertThat(EmojiOutputParser.parse("\uD83D\uDE00")).isEqualTo("\uD83D\uDE00");
    }

    @Test
    void emojiWithSurroundingWhitespace() {
        assertThat(EmojiOutputParser.parse("  \uD83D\uDE00  ")).isEqualTo("\uD83D\uDE00");
    }

    @Test
    void emojiWithSurroundingDoubleQuotes() {
        assertThat(EmojiOutputParser.parse("\"\uD83D\uDE00\"")).isEqualTo("\uD83D\uDE00");
    }

    @Test
    void emojiWithSurroundingSingleQuotes() {
        assertThat(EmojiOutputParser.parse("'\uD83C\uDF89'")).isEqualTo("\uD83C\uDF89");
    }

    @Test
    void multipleEmojiReturnsFirst() {
        assertThat(EmojiOutputParser.parse("\uD83D\uDE00\uD83D\uDE02"))
                .isEqualTo("\uD83D\uDE00");
    }

    @Test
    void textWithEmojiExtractsEmoji() {
        assertThat(EmojiOutputParser.parse("The emoji is \uD83C\uDF89"))
                .isEqualTo("\uD83C\uDF89");
    }

    @Test
    void noEmojiReturnsNull() {
        assertThat(EmojiOutputParser.parse("hello")).isNull();
    }

    @Test
    void nullReturnsNull() {
        assertThat(EmojiOutputParser.parse(null)).isNull();
    }

    @Test
    void blankReturnsNull() {
        assertThat(EmojiOutputParser.parse("   ")).isNull();
    }

    @Test
    void skinToneEmojiPreserved() {
        String thumbsUpMedium = "\uD83D\uDC4D\uD83C\uDFFD";
        assertThat(EmojiOutputParser.parse(thumbsUpMedium))
                .isEqualTo(thumbsUpMedium);
    }

    @Test
    void commonEmojiCharacters() {
        assertThat(EmojiOutputParser.parse("\u2764\uFE0F")).isNotNull();
        assertThat(EmojiOutputParser.parse("\uD83D\uDC4D")).isEqualTo("\uD83D\uDC4D");
        assertThat(EmojiOutputParser.parse("\uD83D\uDE80")).isEqualTo("\uD83D\uDE80");
    }

    @Test
    void fallbackEmojiConstant() {
        assertThat(EmojiOutputParser.FALLBACK_EMOJI).isEqualTo("\uD83D\uDC4D");
    }
}
