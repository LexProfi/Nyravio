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

class ActorTypeTest {

    @Test
    void fromStringParsesKnownValues() {
        assertThat(ActorType.fromString("user")).isEqualTo(ActorType.USER);
        assertThat(ActorType.fromString("ASSISTANT")).isEqualTo(ActorType.ASSISTANT);
        assertThat(ActorType.fromString("System")).isEqualTo(ActorType.SYSTEM);
        assertThat(ActorType.fromString("unknown")).isEqualTo(ActorType.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForNullOrBlank() {
        assertThat(ActorType.fromString(null)).isEqualTo(ActorType.UNKNOWN);
        assertThat(ActorType.fromString("")).isEqualTo(ActorType.UNKNOWN);
        assertThat(ActorType.fromString("  ")).isEqualTo(ActorType.UNKNOWN);
    }

    @Test
    void fromStringDefaultsToUnknownForUnrecognizedValue() {
        assertThat(ActorType.fromString("bot")).isEqualTo(ActorType.UNKNOWN);
    }

    @Test
    void toStorageValueReturnsLowercase() {
        assertThat(ActorType.USER.toStorageValue()).isEqualTo("user");
        assertThat(ActorType.ASSISTANT.toStorageValue()).isEqualTo("assistant");
        assertThat(ActorType.SYSTEM.toStorageValue()).isEqualTo("system");
        assertThat(ActorType.UNKNOWN.toStorageValue()).isEqualTo("unknown");
    }

    @Test
    void roundTripPreservesIdentity() {
        for (ActorType value : ActorType.values()) {
            assertThat(ActorType.fromString(value.toStorageValue())).isEqualTo(value);
        }
    }
}
