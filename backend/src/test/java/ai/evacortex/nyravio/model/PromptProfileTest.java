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
package ai.evacortex.nyravio.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PromptProfileTest {
    @Test
    void stableProfilesLoadDistinctSpecializationsWithoutTransportInstructions() {
        var previews = java.util.Arrays.stream(PromptProfile.values()).map(PromptProfile::preview).toList();
        assertThat(previews).extracting(PromptProfile.Preview::id)
                .contains("GENERAL", "ENGINEERING", "RESEARCH", "WRITING", "CREATIVE");
        assertThat(previews).extracting(PromptProfile.Preview::text).doesNotHaveDuplicates();
        for (var preview : previews) {
            assertThat(preview.text()).isNotBlank().doesNotContain("antArtifact", "read_skill", "search_memory");
        }
    }
}
