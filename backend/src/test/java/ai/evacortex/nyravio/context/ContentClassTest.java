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

import java.util.List;
import org.junit.jupiter.api.Test;

class ContentClassTest {

    @Test
    void allTwelveValuesExist() {
        assertThat(ContentClass.values()).hasSize(12);
    }

    @Test
    void renderRanksAreUniqueAndCoverOneToTwelve() {
        List<Integer> ranks = List.of(
                ContentClass.BASE_INSTRUCTIONS.renderRank(),
                ContentClass.RUNTIME_NOTES.renderRank(),
                ContentClass.TOOL_DESCRIPTIONS.renderRank(),
                ContentClass.DURABLE_USER_FACTS.renderRank(),
                ContentClass.CONDENSED_HISTORY.renderRank(),
                ContentClass.PRIOR_EXCERPTS.renderRank(),
                ContentClass.RETRIEVED_KNOWLEDGE.renderRank(),
                ContentClass.REFERENCED_TURNS.renderRank(),
                ContentClass.MULTIMODAL_CONTENT.renderRank(),
                ContentClass.RECENT_RAW_HISTORY.renderRank(),
                ContentClass.TOOL_RESOURCES.renderRank(),
                ContentClass.CURRENT_INTERACTION.renderRank());

        assertThat(ranks).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
    }

    @Test
    void nonDroppableClasses() {
        assertThat(ContentClass.BASE_INSTRUCTIONS.droppable()).isFalse();
        assertThat(ContentClass.RUNTIME_NOTES.droppable()).isFalse();
        assertThat(ContentClass.TOOL_DESCRIPTIONS.droppable()).isFalse();
        assertThat(ContentClass.CURRENT_INTERACTION.droppable()).isFalse();
    }

    @Test
    void droppableClasses() {
        assertThat(ContentClass.DURABLE_USER_FACTS.droppable()).isTrue();
        assertThat(ContentClass.CONDENSED_HISTORY.droppable()).isTrue();
        assertThat(ContentClass.PRIOR_EXCERPTS.droppable()).isTrue();
        assertThat(ContentClass.RETRIEVED_KNOWLEDGE.droppable()).isTrue();
        assertThat(ContentClass.REFERENCED_TURNS.droppable()).isTrue();
        assertThat(ContentClass.MULTIMODAL_CONTENT.droppable()).isTrue();
        assertThat(ContentClass.RECENT_RAW_HISTORY.droppable()).isTrue();
        assertThat(ContentClass.TOOL_RESOURCES.droppable()).isTrue();
    }

    @Test
    void toolDescriptionsHasZeroStabilityRank() {
        assertThat(ContentClass.TOOL_DESCRIPTIONS.stabilityRank()).isZero();
    }

    @Test
    void defaultBudgets() {
        assertThat(ContentClass.BASE_INSTRUCTIONS.defaultBudgetTokens()).isEqualTo(500);
        assertThat(ContentClass.RUNTIME_NOTES.defaultBudgetTokens()).isEqualTo(200);
        assertThat(ContentClass.TOOL_DESCRIPTIONS.defaultBudgetTokens()).isEqualTo(2000);
        assertThat(ContentClass.DURABLE_USER_FACTS.defaultBudgetTokens()).isEqualTo(500);
        assertThat(ContentClass.CONDENSED_HISTORY.defaultBudgetTokens()).isEqualTo(1000);
        assertThat(ContentClass.PRIOR_EXCERPTS.defaultBudgetTokens()).isEqualTo(800);
        assertThat(ContentClass.RETRIEVED_KNOWLEDGE.defaultBudgetTokens()).isEqualTo(1000);
        assertThat(ContentClass.REFERENCED_TURNS.defaultBudgetTokens()).isEqualTo(1000);
        assertThat(ContentClass.MULTIMODAL_CONTENT.defaultBudgetTokens()).isEqualTo(6000);
        assertThat(ContentClass.RECENT_RAW_HISTORY.defaultBudgetTokens()).isEqualTo(3000);
        assertThat(ContentClass.TOOL_RESOURCES.defaultBudgetTokens()).isEqualTo(2000);
        assertThat(ContentClass.CURRENT_INTERACTION.defaultBudgetTokens()).isZero();
    }

    @Test
    void sortedByRenderOrder() {
        List<ContentClass> ordered = ContentClass.sortedByRenderOrder();
        assertThat(ordered).containsExactly(
                ContentClass.BASE_INSTRUCTIONS,
                ContentClass.RUNTIME_NOTES,
                ContentClass.TOOL_DESCRIPTIONS,
                ContentClass.DURABLE_USER_FACTS,
                ContentClass.CONDENSED_HISTORY,
                ContentClass.PRIOR_EXCERPTS,
                ContentClass.RETRIEVED_KNOWLEDGE,
                ContentClass.REFERENCED_TURNS,
                ContentClass.MULTIMODAL_CONTENT,
                ContentClass.RECENT_RAW_HISTORY,
                ContentClass.TOOL_RESOURCES,
                ContentClass.CURRENT_INTERACTION);
    }

    @Test
    void sortedByStabilityDescExcludesZeroRank() {
        List<ContentClass> ordered = ContentClass.sortedByStabilityDesc();

        assertThat(ordered).doesNotContain(ContentClass.TOOL_DESCRIPTIONS);
        assertThat(ordered).hasSize(11);
        assertThat(ordered.getFirst()).isEqualTo(ContentClass.CONDENSED_HISTORY);
        assertThat(ordered.getLast()).isEqualTo(ContentClass.BASE_INSTRUCTIONS);
    }

    @Test
    void stabilityOrderMatchesSpec() {
        List<ContentClass> ordered = ContentClass.sortedByStabilityDesc();

        assertThat(ordered).containsExactly(
                ContentClass.CONDENSED_HISTORY,
                ContentClass.PRIOR_EXCERPTS,
                ContentClass.MULTIMODAL_CONTENT,
                ContentClass.TOOL_RESOURCES,
                ContentClass.RETRIEVED_KNOWLEDGE,
                ContentClass.DURABLE_USER_FACTS,
                ContentClass.RECENT_RAW_HISTORY,
                ContentClass.REFERENCED_TURNS,
                ContentClass.CURRENT_INTERACTION,
                ContentClass.RUNTIME_NOTES,
                ContentClass.BASE_INSTRUCTIONS);
    }
}
