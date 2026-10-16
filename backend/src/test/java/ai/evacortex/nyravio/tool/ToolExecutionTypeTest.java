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
package ai.evacortex.nyravio.tool;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ToolExecutionTypeTest {

    @Test
    void hasTwoValues() {
        assertThat(ToolExecutionType.values()).hasSize(2);
    }

    @Test
    void valuesAreCorrect() {
        assertThat(ToolExecutionType.valueOf("SIDE_EFFECT"))
                .isEqualTo(ToolExecutionType.SIDE_EFFECT);
        assertThat(ToolExecutionType.valueOf("RESULT_BACK"))
                .isEqualTo(ToolExecutionType.RESULT_BACK);
    }
}
