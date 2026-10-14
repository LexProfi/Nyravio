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
package ai.evacortex.nyravio.tenant;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    @BeforeEach
    void setUp() {
        TenantContext.clear();
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void setAndRequireReturnsTenantId() {
        TenantContext.set("tenant-1");
        assertThat(TenantContext.require()).isEqualTo("tenant-1");
    }

    @Test
    void requireThrowsWhenNotSet() {
        assertThatThrownBy(TenantContext::require)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No tenant context");
    }

    @Test
    void clearRemovesContext() {
        TenantContext.set("tenant-1");
        TenantContext.clear();
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void setRejectsNullId() {
        assertThatThrownBy(() -> TenantContext.set(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void setRejectsBlankId() {
        assertThatThrownBy(() -> TenantContext.set("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contextDoesNotBleedAcrossThreads() throws Exception {
        TenantContext.set("main-tenant");

        Thread other = new Thread(() -> assertThat(TenantContext.get()).isNull());
        other.start();
        other.join();

        assertThat(TenantContext.require()).isEqualTo("main-tenant");
    }
}
