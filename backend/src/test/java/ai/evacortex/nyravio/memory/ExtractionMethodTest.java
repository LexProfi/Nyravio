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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExtractionMethodTest {

    @Test
    void fromStringParsesKnownValues() {
        assertThat(ExtractionMethod.fromString("tool_extraction"))
                .isEqualTo(ExtractionMethod.TOOL_EXTRACTION);
        assertThat(ExtractionMethod.fromString("USER_DIRECT"))
                .isEqualTo(ExtractionMethod.USER_DIRECT);
        assertThat(ExtractionMethod.fromString("Import"))
                .isEqualTo(ExtractionMethod.IMPORT);
        assertThat(ExtractionMethod.fromString("correction"))
                .isEqualTo(ExtractionMethod.CORRECTION);
        assertThat(ExtractionMethod.fromString("unknown"))
                .isEqualTo(ExtractionMethod.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForNullOrBlank() {
        assertThat(ExtractionMethod.fromString(null)).isEqualTo(ExtractionMethod.UNKNOWN);
        assertThat(ExtractionMethod.fromString("")).isEqualTo(ExtractionMethod.UNKNOWN);
        assertThat(ExtractionMethod.fromString("   ")).isEqualTo(ExtractionMethod.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForUnrecognizedValue() {
        assertThat(ExtractionMethod.fromString("magic")).isEqualTo(ExtractionMethod.UNKNOWN);
    }

    @Test
    void toStorageValueReturnsLowercase() {
        assertThat(ExtractionMethod.TOOL_EXTRACTION.toStorageValue())
                .isEqualTo("tool_extraction");
        assertThat(ExtractionMethod.USER_DIRECT.toStorageValue())
                .isEqualTo("user_direct");
        assertThat(ExtractionMethod.IMPORT.toStorageValue()).isEqualTo("import");
    }

    @Test
    void roundTripPreservesIdentity() {
        for (ExtractionMethod value : ExtractionMethod.values()) {
            assertThat(ExtractionMethod.fromString(value.toStorageValue())).isEqualTo(value);
        }
    }
}
