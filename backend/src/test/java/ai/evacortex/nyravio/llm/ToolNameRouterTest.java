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

class ToolNameRouterTest {

    @Test
    void parseSimpleName() {
        var parsed = ToolNameRouter.parse("get_weather");

        assertThat(parsed.serverPrefix()).isNull();
        assertThat(parsed.localName()).isEqualTo("get_weather");
        assertThat(parsed.isExternal()).isFalse();
    }

    @Test
    void parsePrefixedName() {
        var parsed = ToolNameRouter.parse("server::get_weather");

        assertThat(parsed.serverPrefix()).isEqualTo("server");
        assertThat(parsed.localName()).isEqualTo("get_weather");
        assertThat(parsed.isExternal()).isTrue();
    }

    @Test
    void parseMultipleSeparators() {
        var parsed = ToolNameRouter.parse("server::sub::tool");

        assertThat(parsed.serverPrefix()).isEqualTo("server::sub");
        assertThat(parsed.localName()).isEqualTo("tool");
    }

    @Test
    void parseNull() {
        var parsed = ToolNameRouter.parse(null);

        assertThat(parsed.serverPrefix()).isNull();
        assertThat(parsed.localName()).isNull();
    }

    @Test
    void parseEmpty() {
        var parsed = ToolNameRouter.parse("");

        assertThat(parsed.serverPrefix()).isNull();
        assertThat(parsed.localName()).isEmpty();
    }

    @Test
    void parseEmptyPrefix() {
        var parsed = ToolNameRouter.parse("::tool");

        assertThat(parsed.serverPrefix()).isEmpty();
        assertThat(parsed.localName()).isEqualTo("tool");
        assertThat(parsed.isExternal()).isTrue();
    }

    @Test
    void parseSeparatorOnly() {
        var parsed = ToolNameRouter.parse("::");

        assertThat(parsed.serverPrefix()).isEmpty();
        assertThat(parsed.localName()).isEmpty();
        assertThat(parsed.isExternal()).isTrue();
    }

    @Test
    void qualifyProducesCorrectString() {
        String qualified = ToolNameRouter.qualify("srv", "tool");

        assertThat(qualified).isEqualTo("srv::tool");
    }

    @Test
    void separatorConstant() {
        assertThat(ToolNameRouter.SEPARATOR).isEqualTo("::");
    }

    @Test
    void roundTripParseQualify() {
        String original = ToolNameRouter.qualify("myServer", "myTool");
        var parsed = ToolNameRouter.parse(original);

        assertThat(parsed.serverPrefix()).isEqualTo("myServer");
        assertThat(parsed.localName()).isEqualTo("myTool");
    }
}
