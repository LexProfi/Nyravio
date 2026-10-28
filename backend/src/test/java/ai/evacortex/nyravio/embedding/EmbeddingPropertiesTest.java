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

class EmbeddingPropertiesTest {

    @Test
    void defaultValues_appliedWhenZeroOrNegative() {
        var props = new EmbeddingProperties(0, null, 0, -1, 0, 0);
        assertThat(props.dimensions()).isEqualTo(1536);
        assertThat(props.model()).isEqualTo("text-embedding-3-small");
        assertThat(props.timeoutSeconds()).isEqualTo(60);
        assertThat(props.maxRetries()).isEqualTo(2);
        assertThat(props.batchSize()).isEqualTo(100);
    }

    @Test
    void explicitValues_preserved() {
        var props = new EmbeddingProperties(768, "custom-model", 30, 1, 50, 600);
        assertThat(props.dimensions()).isEqualTo(768);
        assertThat(props.model()).isEqualTo("custom-model");
        assertThat(props.timeoutSeconds()).isEqualTo(30);
        assertThat(props.maxRetries()).isEqualTo(1);
        assertThat(props.batchSize()).isEqualTo(50);
    }

    @Test
    void blankModel_usesDefault() {
        var props = new EmbeddingProperties(1536, "  ", 60, 2, 100, 300);
        assertThat(props.model()).isEqualTo("text-embedding-3-small");
    }

    @Test
    void zeroRetries_allowed() {
        var props = new EmbeddingProperties(1536, "model", 60, 0, 100, 300);
        assertThat(props.maxRetries()).isZero();
    }
}
