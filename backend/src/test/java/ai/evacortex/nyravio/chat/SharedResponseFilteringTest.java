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
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the shared endpoint response DTOs exclude internal fields
 * that must not be exposed to unauthenticated users.
 */
class SharedResponseFilteringTest {

    @Test
    void projectsLegacyDocumentLinksWithoutChangingTheOwnerCopy() {
        var message = new ChatMessage();
        String path = "/api/corpora/citations/privateLocator.signature";
        String original = "Plan [Document source](" + path + ") and " + path + " costs 18. %2Fapi%2Fthreads%2Ft%2Fmessages%2Fm%2Fcontext";
        message.setContent(original);
        assertThat(SharedMessageResponse.publicText(message.getContent()))
                .contains("Plan", "costs 18").doesNotContain("privateLocator", "citations/", "threads%2F");
        assertThat(message.getContent()).isEqualTo(original);
    }


    /** Fields that MUST NOT appear in the public shared thread response. */
    private static final Set<String> FORBIDDEN_THREAD_FIELDS = Set.of(
            "ownerId", "modelId", "systemPromptOverride", "memoryExtractionEnabled");

    /** Fields that MUST NOT appear in the public shared message response. */
    private static final Set<String> FORBIDDEN_MESSAGE_FIELDS = Set.of(
            "toolCalls", "toolCallId", "metadata", "modelId", "activeGeneration");

    @Test
    void sharedThreadResponseExcludesSensitiveFields() {
        Set<String> fieldNames = recordFieldNames(SharedThreadResponse.class);

        for (String forbidden : FORBIDDEN_THREAD_FIELDS) {
            assertThat(fieldNames)
                    .as("SharedThreadResponse must not contain field: %s", forbidden)
                    .doesNotContain(forbidden);
        }
    }

    @Test
    void sharedThreadResponseRetainsPublicFields() {
        Set<String> fieldNames = recordFieldNames(SharedThreadResponse.class);

        assertThat(fieldNames).contains("title", "createdAt", "updatedAt").doesNotContain("id", "shareId", "projectId");
    }

    @Test
    void sharedMessageResponseExcludesSensitiveFields() {
        Set<String> fieldNames = recordFieldNames(SharedMessageResponse.class);

        for (String forbidden : FORBIDDEN_MESSAGE_FIELDS) {
            assertThat(fieldNames)
                    .as("SharedMessageResponse must not contain field: %s", forbidden)
                    .doesNotContain(forbidden);
        }
    }

    @Test
    void sharedMessageResponseRetainsPublicFields() {
        Set<String> fieldNames = recordFieldNames(SharedMessageResponse.class);

        assertThat(fieldNames).contains(
                "role", "content", "createdAt", "reactions").doesNotContain("id", "threadId", "attachments", "parentMessageId");
    }

    @Test
    void fullThreadResponseContainsSensitiveFields() {
        // Sanity check: the full response should contain the fields we're filtering out
        Set<String> fieldNames = recordFieldNames(ThreadResponse.class);

        for (String field : FORBIDDEN_THREAD_FIELDS) {
            assertThat(fieldNames)
                    .as("ThreadResponse should contain field: %s", field)
                    .contains(field);
        }
    }

    @Test
    void fullMessageResponseContainsSensitiveFields() {
        Set<String> fieldNames = recordFieldNames(MessageResponse.class);

        for (String field : FORBIDDEN_MESSAGE_FIELDS) {
            assertThat(fieldNames)
                    .as("MessageResponse should contain field: %s", field)
                    .contains(field);
        }
    }

    @Test
    void sharedResponseFieldCountIsSmaller() {
        // Shared DTOs should always have fewer fields than full DTOs
        int fullThread = ThreadResponse.class.getRecordComponents().length;
        int sharedThread = SharedThreadResponse.class.getRecordComponents().length;
        assertThat(sharedThread).isLessThan(fullThread);

        int fullMessage = MessageResponse.class.getRecordComponents().length;
        int sharedMessage = SharedMessageResponse.class.getRecordComponents().length;
        assertThat(sharedMessage).isLessThan(fullMessage);
    }

    private static Set<String> recordFieldNames(Class<? extends Record> clazz) {
        return Arrays.stream(clazz.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
    }
}
