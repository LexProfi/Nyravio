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
package ai.evacortex.nyravio.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KnowledgeRetrievalPropertiesTest {

    @Test
    void defaultValues_appliedWhenInvalid() {
        var props = new KnowledgeRetrievalProperties(null, 0, -1.0, 0, 0, null, 0, 0);
        assertThat(props.mode()).isEqualTo(KnowledgeRetrievalMode.AUTOMATIC);
        assertThat(props.topCount()).isEqualTo(5);
        assertThat(props.minRelevance()).isEqualTo(0.65);
        assertThat(props.timeoutSeconds()).isEqualTo(3);
        assertThat(props.invocationCap()).isEqualTo(3);
        assertThat(props.attributionTemplate()).isEqualTo("From \"%s\" [%s]: %s");
        assertThat(props.maxAccessibleCorpora()).isEqualTo(500);
        assertThat(props.chunkHardMaxCodepoints()).isEqualTo(8192);
    }

    @Test
    void explicitValues_preserved() {
        var props = new KnowledgeRetrievalProperties(
                KnowledgeRetrievalMode.TOOL, 10, 0.5, 5, 5,
                "Source: %s (%s) — %s", 200, 4096);
        assertThat(props.mode()).isEqualTo(KnowledgeRetrievalMode.TOOL);
        assertThat(props.topCount()).isEqualTo(10);
        assertThat(props.minRelevance()).isEqualTo(0.5);
        assertThat(props.timeoutSeconds()).isEqualTo(5);
        assertThat(props.invocationCap()).isEqualTo(5);
        assertThat(props.attributionTemplate()).isEqualTo("Source: %s (%s) — %s");
    }

    @Test
    void zeroMinRelevance_preserved() {
        var props = new KnowledgeRetrievalProperties(
                KnowledgeRetrievalMode.AUTOMATIC, 5, 0.0, 3, 3, null, 0, 0);
        assertThat(props.minRelevance()).isEqualTo(0.0);
    }

    @Test
    void outOfRangeMinRelevance_usesDefault() {
        var above = new KnowledgeRetrievalProperties(null, 5, 1.5, 3, 3, null, 0, 0);
        assertThat(above.minRelevance()).isEqualTo(0.65);

        var below = new KnowledgeRetrievalProperties(null, 5, -0.1, 3, 3, null, 0, 0);
        assertThat(below.minRelevance()).isEqualTo(0.65);
    }

    @Test
    void blankAttributionTemplate_usesDefault() {
        var props = new KnowledgeRetrievalProperties(null, 5, 0.3, 3, 3, "  ", 0, 0);
        assertThat(props.attributionTemplate()).isEqualTo("From \"%s\" [%s]: %s");
    }
}
