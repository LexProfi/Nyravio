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
package ai.evacortex.nyravio.context;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContentBlockTest {

    @Test
    void includedBlockHasNullDegradationReason() {
        var block = new ContentBlock(
                ContentClass.BASE_INSTRUCTIONS,
                List.of(new MessageEntry(
                        LlmRole.SYSTEM, "You are helpful.", null, null)),
                5, 1, 1.0, null, true);

        assertThat(block.included()).isTrue();
        assertThat(block.degradationReason()).isNull();
        assertThat(block.contentClass())
                .isEqualTo(ContentClass.BASE_INSTRUCTIONS);
    }

    @Test
    void droppedBlockHasDegradationReason() {
        var block = new ContentBlock(
                ContentClass.CONDENSED_HISTORY,
                List.of(), 0, 0, 0.0,
                "dropped: emergency compression", false);

        assertThat(block.included()).isFalse();
        assertThat(block.degradationReason())
                .isEqualTo("dropped: emergency compression");
        assertThat(block.tokenCount()).isZero();
    }

    @Test
    void reducedBlockIsIncludedWithReason() {
        var msg = new MessageEntry(
                LlmRole.USER, "short", null, null);
        var block = new ContentBlock(
                ContentClass.RECENT_RAW_HISTORY,
                List.of(msg), 6, 1, 1.0,
                "reduced to 1 turn", true);

        assertThat(block.included()).isTrue();
        assertThat(block.degradationReason())
                .isEqualTo("reduced to 1 turn");
        assertThat(block.itemCount()).isEqualTo(1);
    }
}
