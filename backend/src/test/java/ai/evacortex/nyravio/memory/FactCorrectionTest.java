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

class FactCorrectionTest {

    @Test
    void constructorSetsAllFields() {
        FactCorrection correction = new FactCorrection(
                "t1", "u1", "fact-orig", null,
                "old content", "new content");

        assertThat(correction.getId()).isNotNull();
        assertThat(correction.getTenantId()).isEqualTo("t1");
        assertThat(correction.getUserId()).isEqualTo("u1");
        assertThat(correction.getOriginalFactId()).isEqualTo("fact-orig");
        assertThat(correction.getNewFactId()).isNull();
        assertThat(correction.getOriginalContent()).isEqualTo("old content");
        assertThat(correction.getNewContent()).isEqualTo("new content");
        assertThat(correction.getCorrectedAt()).isNotNull();
    }

    @Test
    void equalityByIdOnly() {
        FactCorrection a = new FactCorrection(
                "t1", "u1", "f1", null, "old", "new");
        FactCorrection b = new FactCorrection(
                "t1", "u1", "f1", null, "old", "new");

        assertThat(a).isNotEqualTo(b);
        assertThat(a).isEqualTo(a);
    }

    @Test
    void hashCodeConsistent() {
        FactCorrection c = new FactCorrection(
                "t1", "u1", "f1", null, "old", "new");

        assertThat(c.hashCode()).isEqualTo(c.hashCode());
    }

    @Test
    void legacyConstructorDefaultsVersionFieldsToNull() {
        FactCorrection c = new FactCorrection(
                "t1", "u1", "f1", null, "old", "new");

        assertThat(c.getOriginalVersion()).isNull();
        assertThat(c.getNewVersion()).isNull();
        assertThat(c.getCorrectedBy()).isNull();
    }

    @Test
    void fullConstructorSetsVersionFields() {
        FactCorrection c = new FactCorrection(
                "t1", "u1", "f1", null, "old", "new", 1, 2, "user");

        assertThat(c.getOriginalVersion()).isEqualTo(1);
        assertThat(c.getNewVersion()).isEqualTo(2);
        assertThat(c.getCorrectedBy()).isEqualTo("user");
    }
}
