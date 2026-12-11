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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class MessageInsertionTest {

    @Test
    void insertAfterSingleSystemMessage() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.USER, "hello"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, newEntry);

        assertThat(result).hasSize(3);
        assertThat(result.get(0).content()).isEqualTo("sys");
        assertThat(result.get(1).content()).isEqualTo("injected");
        assertThat(result.get(2).content()).isEqualTo("hello");
    }

    @Test
    void insertAfterLastOfMultipleSystemMessages() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys1"),
                msg(LlmRole.SYSTEM, "sys2"),
                msg(LlmRole.USER, "hello"),
                msg(LlmRole.ASSISTANT, "hi"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, newEntry);

        assertThat(result).hasSize(5);
        assertThat(result.get(0).content()).isEqualTo("sys1");
        assertThat(result.get(1).content()).isEqualTo("sys2");
        assertThat(result.get(2).content()).isEqualTo("injected");
        assertThat(result.get(3).content()).isEqualTo("hello");
        assertThat(result.get(4).content()).isEqualTo("hi");
    }

    @Test
    void insertAtIndexZeroWhenNoSystemMessages() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.USER, "hello"),
                msg(LlmRole.ASSISTANT, "hi"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, newEntry);

        assertThat(result).hasSize(3);
        assertThat(result.get(0).content()).isEqualTo("injected");
        assertThat(result.get(1).content()).isEqualTo("hello");
        assertThat(result.get(2).content()).isEqualTo("hi");
    }

    @Test
    void developerRoleRecognizedAsSystemClass() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.DEVELOPER, "dev"),
                msg(LlmRole.USER, "hello"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, newEntry);

        assertThat(result).hasSize(4);
        assertThat(result.get(0).content()).isEqualTo("sys");
        assertThat(result.get(1).content()).isEqualTo("dev");
        assertThat(result.get(2).content()).isEqualTo("injected");
        assertThat(result.get(3).content()).isEqualTo("hello");
    }

    @Test
    void insertAfterNonContiguousDeveloperMessage() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.USER, "hello"),
                msg(LlmRole.DEVELOPER, "late-dev"),
                msg(LlmRole.USER, "follow-up"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, newEntry);

        assertThat(result).hasSize(5);
        assertThat(result.get(0).content()).isEqualTo("sys");
        assertThat(result.get(1).content()).isEqualTo("hello");
        assertThat(result.get(2).content()).isEqualTo("late-dev");
        assertThat(result.get(3).content()).isEqualTo("injected");
        assertThat(result.get(4).content()).isEqualTo("follow-up");
    }

    @Test
    void insertMultipleEntries() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.USER, "hello"));

        List<MessageEntry> entries = List.of(
                msg(LlmRole.SYSTEM, "injected1"),
                msg(LlmRole.SYSTEM, "injected2"));

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, entries);

        assertThat(result).hasSize(4);
        assertThat(result.get(0).content()).isEqualTo("sys");
        assertThat(result.get(1).content()).isEqualTo("injected1");
        assertThat(result.get(2).content()).isEqualTo("injected2");
        assertThat(result.get(3).content()).isEqualTo("hello");
    }

    @Test
    void originalListNotMutated() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.USER, "hello"));

        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        MessageInsertion.insertAfterLastSystem(messages, newEntry);

        assertThat(messages).hasSize(2);
    }

    @Test
    void resultListIsUnmodifiable() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.USER, "hello"));

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, msg(LlmRole.SYSTEM, "sys"));

        assertThatThrownBy(() ->
                result.add(msg(LlmRole.USER, "extra")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void nullMessagesListTreatedAsEmpty() {
        MessageEntry newEntry = msg(LlmRole.SYSTEM, "injected");

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        null, newEntry);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).content()).isEqualTo("injected");
    }

    @Test
    void emptyEntriesListReturnsOriginal() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.USER, "hello"));

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, List.of());

        assertThat(result).isSameAs(messages);
    }

    @Test
    void nullEntriesListReturnsOriginal() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.USER, "hello"));

        List<MessageEntry> result =
                MessageInsertion.insertAfterLastSystem(
                        messages, (List<MessageEntry>) null);

        assertThat(result).isSameAs(messages);
    }

    // ── insertBeforeLastUser regressions ──

    @Test
    void insertBeforeLastUserPlacesEntryAdjacentToQuery() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.USER, "first question"),
                msg(LlmRole.ASSISTANT, "answer"),
                msg(LlmRole.USER, "current query"));
        MessageEntry search = msg(LlmRole.USER, "search results");
        List<MessageEntry> result =
                MessageInsertion.insertBeforeLastUser(messages, search);
        assertThat(result).hasSize(5);
        assertThat(result.get(3).content()).isEqualTo("search results");
        assertThat(result.get(4).content()).isEqualTo("current query");
    }

    @Test
    void insertBeforeLastUserSkipsNamedServiceMessages() {
        MessageEntry serviceMsg = new MessageEntry(
                LlmRole.USER, "memory facts", null, null,
                null, "nyravio.memory_facts");
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                serviceMsg,
                msg(LlmRole.USER, "current query"));
        MessageEntry entry = msg(LlmRole.USER, "injected");
        List<MessageEntry> result =
                MessageInsertion.insertBeforeLastUser(messages, entry);
        // Should insert before "current query" (the genuine user msg),
        // not before the named service message
        assertThat(result.get(result.size() - 1).content())
                .isEqualTo("current query");
        assertThat(result.get(result.size() - 2).content())
                .isEqualTo("injected");
    }

    @Test
    void insertBeforeLastUserFallsBackToAfterSystemWhenNoUserMessage() {
        List<MessageEntry> messages = List.of(
                msg(LlmRole.SYSTEM, "sys"),
                msg(LlmRole.ASSISTANT, "hello"));
        MessageEntry entry = msg(LlmRole.USER, "injected");
        List<MessageEntry> result =
                MessageInsertion.insertBeforeLastUser(messages, entry);
        assertThat(result).hasSize(3);
        assertThat(result.get(1).content()).isEqualTo("injected");
    }

    private static MessageEntry msg(LlmRole role, String content) {
        return new MessageEntry(role, content, null, null);
    }
}
