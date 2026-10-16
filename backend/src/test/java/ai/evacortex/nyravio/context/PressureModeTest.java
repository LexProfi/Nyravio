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

import org.junit.jupiter.api.Test;

class PressureModeTest {

    @Test
    void allFourModesExist() {
        assertThat(PressureMode.values()).containsExactly(
                PressureMode.NORMAL,
                PressureMode.SOFT_COMPRESSION,
                PressureMode.HARD_COMPRESSION,
                PressureMode.EMERGENCY);
    }

    @Test
    void valueOfRoundTrips() {
        for (PressureMode mode : PressureMode.values()) {
            assertThat(PressureMode.valueOf(mode.name())).isEqualTo(mode);
        }
    }
}
