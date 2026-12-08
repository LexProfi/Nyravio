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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StoreFactCommandTest {

    @Test
    void toolRememberAcceptsUserOrigin() {
        var cmd = new StoreFactCommand.ToolRemember(
                "t", "u", "fact", "preference",
                "conv", "proj", null,
                OriginAuthor.USER, "direct", null,
                java.util.List.of(),
                "msg:m1", "m1", "conv", null, null, null,
                "test-reservation", java.time.Instant.now().plusSeconds(300));

        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.USER);
        assertThat(cmd.extractionMethod()).isEqualTo(ExtractionMethod.TOOL_EXTRACTION);
    }

    @Test
    void toolRememberAcceptsAssistantOrigin() {
        var cmd = new StoreFactCommand.ToolRemember(
                "t", "u", "fact", "preference",
                "conv", "proj", null,
                OriginAuthor.ASSISTANT, null, null,
                java.util.List.of(),
                null, null, null, null, null, null,
                "test-reservation", java.time.Instant.now().plusSeconds(300));

        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.ASSISTANT);
    }

    @Test
    void toolRememberRejectsSystemOrigin() {
        assertThatThrownBy(() -> new StoreFactCommand.ToolRemember(
                "t", "u", "fact", "preference",
                "conv", "proj", null,
                OriginAuthor.SYSTEM, null, null,
                java.util.List.of(),
                null, null, null, null, null, null,
                "test-reservation", java.time.Instant.now().plusSeconds(300)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("USER or ASSISTANT");
    }

    @Test
    void toolRememberRejectsUnknownOrigin() {
        assertThatThrownBy(() -> new StoreFactCommand.ToolRemember(
                "t", "u", "fact", "preference",
                "conv", "proj", null,
                OriginAuthor.UNKNOWN, null, null,
                java.util.List.of(),
                null, null, null, null, null, null,
                "test-reservation", java.time.Instant.now().plusSeconds(300)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("USER or ASSISTANT");
    }

    @Test
    void userDirectAlwaysHasUserOrigin() {
        var cmd = new StoreFactCommand.UserDirect(
                "t", "u", "fact", "preference", "proj");

        assertThat(cmd.originAuthor()).isEqualTo(OriginAuthor.USER);
        assertThat(cmd.extractionMethod()).isEqualTo(ExtractionMethod.USER_DIRECT);
    }

    @Test
    void userDirectHasNoSourceFields() {
        var cmd = new StoreFactCommand.UserDirect(
                "t", "u", "fact", "preference", "proj");

        assertThat(cmd.sourceMessageId()).isNull();
        assertThat(cmd.sourceReference()).isNull();
        assertThat(cmd.sourceConversationId()).isNull();
        assertThat(cmd.conversationId()).isNull();
        assertThat(cmd.confidence()).isNull();
    }

    @Test
    void storeFactCommandIsSealed() {
        assertThat(StoreFactCommand.class.isSealed()).isTrue();
        assertThat(StoreFactCommand.class.getPermittedSubclasses())
                .hasSize(2)
                .extracting(Class::getSimpleName)
                .containsExactlyInAnyOrder("ToolRemember", "UserDirect");
    }
}
