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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TenantPropertiesTest {

    @Test
    void defaultIdFallsBackToDefault() {
        var props = new TenantProperties(true, null, null);
        assertThat(props.defaultId()).isEqualTo("default");
    }

    @Test
    void invalidDefaultIdThrows() {
        assertThatThrownBy(() -> new TenantProperties(true, "!invalid!", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must match pattern");
    }

    @Test
    void nullPoolConfigGetsDefaults() {
        var props = new TenantProperties(true, "test", null);
        assertThat(props.pool()).isNotNull();
        assertThat(props.pool().maximumPoolSize()).isEqualTo(10);
        assertThat(props.pool().minimumIdle()).isEqualTo(2);
        assertThat(props.pool().connectionTimeoutMs()).isEqualTo(30_000L);
        assertThat(props.pool().maxLifetimeMs()).isEqualTo(1_800_000L);
        assertThat(props.pool().revalidationIntervalMs()).isEqualTo(30_000L);
    }

    @Test
    void poolConfigClampsInvalidValues() {
        var pool = new TenantProperties.PoolConfig(0, -1, 500, 100, 1000);
        assertThat(pool.maximumPoolSize()).isEqualTo(10);
        assertThat(pool.minimumIdle()).isEqualTo(2);
        assertThat(pool.connectionTimeoutMs()).isEqualTo(30_000L);
        assertThat(pool.maxLifetimeMs()).isEqualTo(1_800_000L);
        assertThat(pool.revalidationIntervalMs()).isEqualTo(30_000L);
    }

    @Test
    void poolConfigAcceptsValidValues() {
        var pool = new TenantProperties.PoolConfig(5, 1, 10_000, 600_000, 15_000);
        assertThat(pool.maximumPoolSize()).isEqualTo(5);
        assertThat(pool.minimumIdle()).isEqualTo(1);
        assertThat(pool.connectionTimeoutMs()).isEqualTo(10_000L);
        assertThat(pool.maxLifetimeMs()).isEqualTo(600_000L);
        assertThat(pool.revalidationIntervalMs()).isEqualTo(15_000L);
    }
}
