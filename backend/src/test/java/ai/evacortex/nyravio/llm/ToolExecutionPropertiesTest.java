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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolExecutionPropertiesTest {

    @Test
    void customValuesPreserved() {
        var props = new ToolExecutionProperties(32, 5, 15, 60);

        assertThat(props.maxCallsPerResponse()).isEqualTo(32);
        assertThat(props.maxIterations()).isEqualTo(5);
        assertThat(props.perCallTimeoutSeconds()).isEqualTo(15);
        assertThat(props.wallClockTimeoutSeconds()).isEqualTo(60);
    }

    @Test
    void zeroValuesGetDefaults() {
        var props = new ToolExecutionProperties(0, 0, 0, 0);

        assertThat(props.maxCallsPerResponse())
                .isEqualTo(ToolExecutionProperties.DEFAULT_MAX_CALLS);
        assertThat(props.maxIterations())
                .isEqualTo(ToolExecutionProperties.DEFAULT_MAX_ITERATIONS);
        assertThat(props.perCallTimeoutSeconds())
                .isEqualTo(ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT);
        assertThat(props.wallClockTimeoutSeconds())
                .isEqualTo(ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT);
    }

    @Test
    void negativeValuesGetDefaults() {
        var props = new ToolExecutionProperties(-1, -1, -1, -1);

        assertThat(props.maxCallsPerResponse())
                .isEqualTo(ToolExecutionProperties.DEFAULT_MAX_CALLS);
        assertThat(props.maxIterations())
                .isEqualTo(ToolExecutionProperties.DEFAULT_MAX_ITERATIONS);
        assertThat(props.perCallTimeoutSeconds())
                .isEqualTo(ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT);
        assertThat(props.wallClockTimeoutSeconds())
                .isEqualTo(ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT);
    }

    @Test
    void partialDefaults() {
        var props = new ToolExecutionProperties(0, 5, 0, 60);

        assertThat(props.maxCallsPerResponse())
                .isEqualTo(ToolExecutionProperties.DEFAULT_MAX_CALLS);
        assertThat(props.maxIterations()).isEqualTo(5);
        assertThat(props.perCallTimeoutSeconds())
                .isEqualTo(ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT);
        assertThat(props.wallClockTimeoutSeconds()).isEqualTo(60);
    }

    @Test
    void defaultConstants() {
        assertThat(ToolExecutionProperties.DEFAULT_MAX_CALLS).isEqualTo(64);
        assertThat(ToolExecutionProperties.DEFAULT_MAX_ITERATIONS).isEqualTo(10);
        assertThat(ToolExecutionProperties.DEFAULT_PER_CALL_TIMEOUT).isEqualTo(30);
        assertThat(ToolExecutionProperties.DEFAULT_WALL_CLOCK_TIMEOUT).isEqualTo(120);
    }
}
