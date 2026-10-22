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
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.llm.ToolNameRouter;
import org.junit.jupiter.api.Test;

class PersonalToolRegistryTest {

    @Test
    void qualifyPersonalBuildsCorrectName() {
        String result = PersonalToolRegistry.qualifyPersonal(
                "Gmail", "send_email");
        assertThat(result)
                .isEqualTo("personal::Gmail::send_email");
    }

    @Test
    void isPersonalToolReturnsTrueForPersonalPrefix() {
        assertThat(PersonalToolRegistry.isPersonalTool(
                "personal::Gmail::send_email")).isTrue();
    }

    @Test
    void isPersonalToolReturnsFalseForExternalTool() {
        assertThat(PersonalToolRegistry.isPersonalTool(
                "Gmail::send_email")).isFalse();
    }

    @Test
    void isPersonalToolReturnsFalseForBuiltIn() {
        assertThat(PersonalToolRegistry.isPersonalTool(
                "remember_fact")).isFalse();
    }

    @Test
    void isPersonalToolReturnsFalseForNull() {
        assertThat(PersonalToolRegistry.isPersonalTool(null))
                .isFalse();
    }

    @Test
    void extractServerNameFromPrefix() {
        String result = PersonalToolRegistry.extractServerName(
                "personal::Gmail");
        assertThat(result).isEqualTo("Gmail");
    }

    @Test
    void extractServerNameWithoutPrefix() {
        String result = PersonalToolRegistry.extractServerName(
                "Gmail");
        assertThat(result).isEqualTo("Gmail");
    }

    @Test
    void extractServerNameNull() {
        assertThat(PersonalToolRegistry.extractServerName(null))
                .isNull();
    }

    @Test
    void toolNameRouterParsesPersonalQualifiedName() {
        ToolNameRouter.ParsedName parsed =
                ToolNameRouter.parse("personal::Gmail::send_email");

        assertThat(parsed.isExternal()).isTrue();
        assertThat(parsed.serverPrefix())
                .isEqualTo("personal::Gmail");
        assertThat(parsed.localName()).isEqualTo("send_email");
    }

    @Test
    void personalPrefixIsConstant() {
        assertThat(PersonalToolRegistry.PERSONAL_PREFIX)
                .isEqualTo("personal");
    }
}
