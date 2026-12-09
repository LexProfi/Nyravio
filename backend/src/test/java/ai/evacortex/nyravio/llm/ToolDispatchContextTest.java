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
package ai.evacortex.nyravio.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ToolDispatchContextTest {

    @Test
    void validConstructionWithAllFields() {
        var ctx = new ToolDispatchContext("tenant-1", "user-1", "proj-1", "corr-1", "conv-1");

        assertThat(ctx.tenantId()).isEqualTo("tenant-1");
        assertThat(ctx.userId()).isEqualTo("user-1");
        assertThat(ctx.projectId()).isEqualTo("proj-1");
        assertThat(ctx.correlationId()).isEqualTo("corr-1");
        assertThat(ctx.conversationId()).isEqualTo("conv-1");
    }

    @Test
    void nullTenantIdThrows() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ToolDispatchContext(null, "user-1", "proj-1", "corr-1", "conv-1"));
    }

    @Test
    void blankTenantIdThrows() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ToolDispatchContext("   ", "user-1", "proj-1", "corr-1", "conv-1"));
    }

    @Test
    void nullUserIdThrows() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ToolDispatchContext(
                        "tenant-1", null, null, null, null));
    }

    @Test
    void blankUserIdThrows() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ToolDispatchContext(
                        "tenant-1", "   ", null, null, null));
    }

    @Test
    void optionalFieldsCanBeNull() {
        var ctx = new ToolDispatchContext(
                "tenant-1", "user-1", null, null, null);

        assertThat(ctx.tenantId()).isEqualTo("tenant-1");
        assertThat(ctx.userId()).isEqualTo("user-1");
        assertThat(ctx.projectId()).isNull();
        assertThat(ctx.correlationId()).isNull();
        assertThat(ctx.conversationId()).isNull();
    }

    @Test
    void recordEquality() {
        var ctx1 = new ToolDispatchContext("t", "u", "p", "c", "v");
        var ctx2 = new ToolDispatchContext("t", "u", "p", "c", "v");

        assertThat(ctx1).isEqualTo(ctx2);
        assertThat(ctx1.hashCode()).isEqualTo(ctx2.hashCode());
    }
}
