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
package ai.evacortex.nyravio.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HybridSearchPropertiesTest {

    @Test
    void allDefaultsAppliedWhenZeros() {
        HybridSearchProperties props = new HybridSearchProperties(
                0, 0, 0, 0, true, 0, 0, 0, 0, 0, 0.25, 0);

        assertThat(props.defaultServiceLimit()).isEqualTo(30);
        assertThat(props.defaultApiPageSize()).isEqualTo(50);
        assertThat(props.maxResultCount()).isEqualTo(200);
        assertThat(props.perPathTimeoutSeconds()).isEqualTo(5);
        assertThat(props.maxQueryLength()).isEqualTo(500);
        assertThat(props.minQueryLength()).isEqualTo(2);
        assertThat(props.snippetMessageFetch()).isEqualTo(20);
        assertThat(props.snippetMaxLength()).isEqualTo(200);
        assertThat(props.fusionOffsetConstant()).isEqualTo(60);
        assertThat(props.keywordFetchMultiplier()).isEqualTo(2);
    }

    @Test
    void invalidValuesReplacedWithDefaults() {
        HybridSearchProperties props = new HybridSearchProperties(
                -1, -5, -10, -3, false, -1, -1, -1, -1, -1, -0.5, -1);

        assertThat(props.defaultServiceLimit()).isEqualTo(30);
        assertThat(props.perPathTimeoutSeconds()).isEqualTo(5);
        assertThat(props.semanticMinRelevance()).isEqualTo(0.25);
        assertThat(props.hybridModeEnabled()).isFalse();
    }

    @Test
    void validCustomValuesPreserved() {
        HybridSearchProperties props = new HybridSearchProperties(
                10, 25, 100, 3, false, 250, 3, 15, 150, 40, 0.5, 3);

        assertThat(props.defaultServiceLimit()).isEqualTo(10);
        assertThat(props.defaultApiPageSize()).isEqualTo(25);
        assertThat(props.maxResultCount()).isEqualTo(100);
        assertThat(props.perPathTimeoutSeconds()).isEqualTo(3);
        assertThat(props.hybridModeEnabled()).isFalse();
        assertThat(props.maxQueryLength()).isEqualTo(250);
        assertThat(props.minQueryLength()).isEqualTo(3);
        assertThat(props.snippetMessageFetch()).isEqualTo(15);
        assertThat(props.snippetMaxLength()).isEqualTo(150);
        assertThat(props.fusionOffsetConstant()).isEqualTo(40);
        assertThat(props.semanticMinRelevance()).isEqualTo(0.5);
        assertThat(props.keywordFetchMultiplier()).isEqualTo(3);
    }

    @Test
    void semanticMinRelevanceClampedOutOfRange() {
        HybridSearchProperties tooHigh = new HybridSearchProperties(
                0, 0, 0, 0, true, 0, 0, 0, 0, 0, 1.5, 0);
        assertThat(tooHigh.semanticMinRelevance()).isEqualTo(0.25);

        HybridSearchProperties tooLow = new HybridSearchProperties(
                0, 0, 0, 0, true, 0, 0, 0, 0, 0, -0.1, 0);
        assertThat(tooLow.semanticMinRelevance()).isEqualTo(0.25);

        HybridSearchProperties atZero = new HybridSearchProperties(
                0, 0, 0, 0, true, 0, 0, 0, 0, 0, 0.0, 0);
        assertThat(atZero.semanticMinRelevance()).isEqualTo(0.0);

        HybridSearchProperties atOne = new HybridSearchProperties(
                0, 0, 0, 0, true, 0, 0, 0, 0, 0, 1.0, 0);
        assertThat(atOne.semanticMinRelevance()).isEqualTo(1.0);
    }
}
