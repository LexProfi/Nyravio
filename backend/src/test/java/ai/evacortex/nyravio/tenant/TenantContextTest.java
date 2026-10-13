/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tenant;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TenantContextTest {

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
