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

class ConversationHistoryTest {
    private final MessageEntry question = new MessageEntry(LlmRole.USER, "read", null, null);
    private final MessageEntry call = new MessageEntry(LlmRole.ASSISTANT, null, null, """
            [{"id":"a","type":"function","function":{"name":"read","arguments":"{}"}}]
            """);
    private final MessageEntry result = new MessageEntry(LlmRole.TOOL, "answer", "a", null);

    @Test
    void classificationKeepsContinuationAndAttachmentButDropsOldProviderContent() {
        var stale = new MessageEntry(LlmRole.USER, "old", null, null, null,
                DurableUserFactsProvider.MEMORY_BLOCK_NAME);
        var attachment = new MessageEntry(LlmRole.USER, "file", null, null, null, "nyravio.attachment");
        var groups = ConversationHistory.classify(List.of(stale, attachment, question, call, result), 1);
        assertThat(groups).containsOnlyKeys(ContentClass.CURRENT_INTERACTION);
        assertThat(groups.get(ContentClass.CURRENT_INTERACTION)).containsExactly(attachment, question, call, result);
    }

    @Test
    void renderingUsesSourceIdentityAndRejectsPartialChains() {
        var repeated = new MessageEntry(LlmRole.USER, "read", null, null);
        var source = List.of(question, call, result, repeated);
        var latest = block(List.of(repeated));
        assertThat(ConversationHistory.renderWindow(List.of(latest, block(List.of(call))), source))
                .singleElement().isSameAs(repeated);
        assertThat(ConversationHistory.renderWindow(List.of(latest, block(List.of(call, result))), source))
                .containsExactly(call, result, repeated);
    }

    @Test
    void trimmingUsesClassLimitAndNeverSplitsOrSkipsAnOversizedNewestTurn() {
        var properties = new ContextEngineProperties(true, 16000, 4096, 2, 1,
                0.70, 0.85, 0.95, 0.3, 0.3, 0.2, 2000, true, 2000, 200, 3600);
        var earlier = new MessageEntry(LlmRole.USER, "a", null, null);
        var source = List.of(earlier, question, call, result);
        int full = TokenEstimator.estimate(source);
        int latest = TokenEstimator.estimate(List.of(question, call, result));
        assertThat(ContextBlockTrimmer.trim(ContentClass.REFERENCED_TURNS, source, full, properties))
                .containsExactly(question, call, result);
        assertThat(ContextBlockTrimmer.trim(ContentClass.RECENT_RAW_HISTORY, source, full, properties))
                .containsExactlyElementsOf(source);
        assertThat(ContextBlockTrimmer.trim(ContentClass.RECENT_RAW_HISTORY, source, latest, properties))
                .containsExactly(question, call, result);
        assertThat(ContextBlockTrimmer.trim(ContentClass.RECENT_RAW_HISTORY, source, latest - 1, properties))
                .isEmpty();
    }

    private static ContentBlock block(List<MessageEntry> messages) {
        return new ContentBlock(ContentClass.REFERENCED_TURNS, messages,
                TokenEstimator.estimate(messages), messages.size(), 1.0, null, true);
    }
}
