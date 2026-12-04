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

class OriginAuthorTest {

    @Test
    void fromStringParsesKnownValues() {
        assertThat(OriginAuthor.fromString("user")).isEqualTo(OriginAuthor.USER);
        assertThat(OriginAuthor.fromString("ASSISTANT")).isEqualTo(OriginAuthor.ASSISTANT);
        assertThat(OriginAuthor.fromString("System")).isEqualTo(OriginAuthor.SYSTEM);
        assertThat(OriginAuthor.fromString("unknown")).isEqualTo(OriginAuthor.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForNullOrBlank() {
        assertThat(OriginAuthor.fromString(null)).isEqualTo(OriginAuthor.UNKNOWN);
        assertThat(OriginAuthor.fromString("")).isEqualTo(OriginAuthor.UNKNOWN);
        assertThat(OriginAuthor.fromString("  ")).isEqualTo(OriginAuthor.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForUnrecognizedValue() {
        assertThat(OriginAuthor.fromString("robot")).isEqualTo(OriginAuthor.UNKNOWN);
    }

    @Test
    void toStorageValueReturnsLowercase() {
        assertThat(OriginAuthor.USER.toStorageValue()).isEqualTo("user");
        assertThat(OriginAuthor.ASSISTANT.toStorageValue()).isEqualTo("assistant");
        assertThat(OriginAuthor.SYSTEM.toStorageValue()).isEqualTo("system");
        assertThat(OriginAuthor.UNKNOWN.toStorageValue()).isEqualTo("unknown");
    }

    @Test
    void roundTripPreservesIdentity() {
        for (OriginAuthor value : OriginAuthor.values()) {
            assertThat(OriginAuthor.fromString(value.toStorageValue())).isEqualTo(value);
        }
    }
}
