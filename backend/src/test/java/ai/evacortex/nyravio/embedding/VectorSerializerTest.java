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
package ai.evacortex.nyravio.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VectorSerializerTest {

    @Test
    void serializesFloatArray() {
        float[] vector = {0.1f, 0.2f, 0.3f};
        String result = VectorSerializer.serialize(vector);
        assertThat(result).isEqualTo("[0.1,0.2,0.3]");
    }

    @Test
    void serializesEmptyArray() {
        float[] vector = {};
        String result = VectorSerializer.serialize(vector);
        assertThat(result).isEqualTo("[]");
    }

    @Test
    void serializeNull_returnsNull() {
        assertThat(VectorSerializer.serialize(null)).isNull();
    }

    @Test
    void deserializesBracketedString() {
        float[] result = VectorSerializer.deserialize("[0.1,0.2,0.3]");
        assertThat(result).containsExactly(0.1f, 0.2f, 0.3f);
    }

    @Test
    void deserializesUnbracketedString() {
        float[] result = VectorSerializer.deserialize("0.1,0.2,0.3");
        assertThat(result).containsExactly(0.1f, 0.2f, 0.3f);
    }

    @Test
    void deserializeNull_returnsNull() {
        assertThat(VectorSerializer.deserialize(null)).isNull();
    }

    @Test
    void deserializeBlank_returnsNull() {
        assertThat(VectorSerializer.deserialize("  ")).isNull();
    }

    @Test
    void roundTrip() {
        float[] original = {-0.5f, 0.0f, 1.0f, 0.123456f};
        String serialized = VectorSerializer.serialize(original);
        float[] deserialized = VectorSerializer.deserialize(serialized);
        assertThat(deserialized).containsExactly(original);
    }

    @Test
    void handlesNegativeValues() {
        float[] vector = {-1.0f, -0.5f, 0.0f};
        String result = VectorSerializer.serialize(vector);
        assertThat(result).isEqualTo("[-1.0,-0.5,0.0]");
        assertThat(VectorSerializer.deserialize(result)).containsExactly(vector);
    }

    @Test
    void handlesSingleElement() {
        float[] vector = {0.42f};
        String result = VectorSerializer.serialize(vector);
        assertThat(result).isEqualTo("[0.42]");
        assertThat(VectorSerializer.deserialize(result)).containsExactly(0.42f);
    }
}
