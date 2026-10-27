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
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ToolLoopLimitsTest {

    @Test
    void validConstructionSucceeds() {
        ToolLoopLimits limits = new ToolLoopLimits(25, 50, 30, 300);

        assertThat(limits.maxIterations()).isEqualTo(25);
        assertThat(limits.maxCallsPerResponse()).isEqualTo(50);
        assertThat(limits.perCallTimeoutSeconds()).isEqualTo(30);
        assertThat(limits.wallClockTimeoutSeconds()).isEqualTo(300);
    }

    @Test
    void zeroMaxIterationsThrows() {
        assertThatThrownBy(() -> new ToolLoopLimits(0, 10, 30, 300))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxIterations");
    }

    @Test
    void negativeMaxIterationsThrows() {
        assertThatThrownBy(() -> new ToolLoopLimits(-1, 10, 30, 300))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxIterations");
    }

    @Test
    void zeroMaxCallsPerResponseThrows() {
        assertThatThrownBy(() -> new ToolLoopLimits(10, 0, 30, 300))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxCallsPerResponse");
    }

    @Test
    void zeroPerCallTimeoutThrows() {
        assertThatThrownBy(() -> new ToolLoopLimits(10, 10, 0, 300))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("perCallTimeoutSeconds");
    }

    @Test
    void zeroWallClockTimeoutThrows() {
        assertThatThrownBy(() -> new ToolLoopLimits(10, 10, 30, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("wallClockTimeoutSeconds");
    }

    @Test
    void recordEquality() {
        ToolLoopLimits a = new ToolLoopLimits(25, 50, 30, 300);
        ToolLoopLimits b = new ToolLoopLimits(25, 50, 30, 300);
        ToolLoopLimits c = new ToolLoopLimits(10, 50, 30, 300);

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a).isNotEqualTo(c);
    }
}
