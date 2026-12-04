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

import java.lang.reflect.Field;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class UserFactTest {

    @Test
    void constructorSetsAllFields() {
        UserFact fact = new UserFact(
                "t1", "u1", "Likes Java", "preference",
                "conv1", "proj1", 0.95);

        assertThat(fact.getId()).isNotNull().isNotBlank();
        assertThat(fact.getTenantId()).isEqualTo("t1");
        assertThat(fact.getUserId()).isEqualTo("u1");
        assertThat(fact.getContent()).isEqualTo("Likes Java");
        assertThat(fact.getCategory()).isEqualTo("preference");
        assertThat(fact.getConversationId()).isEqualTo("conv1");
        assertThat(fact.getProjectId()).isEqualTo("proj1");
        assertThat(fact.getConfidence()).isEqualTo(0.95);
        assertThat(fact.isForgotten()).isFalse();
        assertThat(fact.getForgottenAt()).isNull();
        assertThat(fact.getCreatedAt()).isNotNull();
        assertThat(fact.getUpdatedAt()).isNotNull();
    }

    @Test
    void constructorGeneratesUniqueIds() {
        UserFact a = new UserFact(
                "t1", "u1", "fact a", "general", null, null, null);
        UserFact b = new UserFact(
                "t1", "u1", "fact b", "general", null, null, null);

        assertThat(a.getId()).isNotEqualTo(b.getId());
    }

    @Test
    void equalsAndHashCodeBasedOnId() {
        UserFact a = new UserFact(
                "t1", "u1", "fact a", "general", null, null, null);
        UserFact b = new UserFact(
                "t1", "u1", "fact b", "general", null, null, null);

        assertThat(a).isNotEqualTo(b);
        assertThat(a).isEqualTo(a);
        assertThat(a.hashCode()).isEqualTo(a.hashCode());
        assertThat(a.hashCode()).isNotEqualTo(b.hashCode());
    }

    @Test
    void equalsReturnsFalseForNull() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        assertThat(fact).isNotEqualTo(null);
    }

    @Test
    void forgottenMutators() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        assertThat(fact.isForgotten()).isFalse();
        fact.setForgotten(true);
        assertThat(fact.isForgotten()).isTrue();
    }

    @Test
    void contentAndCategoryMutators() {
        UserFact fact = new UserFact(
                "t1", "u1", "original", "general", null, null, null);

        fact.setContent("updated");
        fact.setCategory("preference");
        assertThat(fact.getContent()).isEqualTo("updated");
        assertThat(fact.getCategory()).isEqualTo("preference");
    }

    @Test
    void nullableFieldsAccepted() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        assertThat(fact.getConversationId()).isNull();
        assertThat(fact.getProjectId()).isNull();
        assertThat(fact.getConfidence()).isNull();
    }

    @Test
    void onPrePersistSetsTimestampsWhenNull() throws Exception {
        UserFact fact = new UserFact();
        clearTimestamps(fact);

        fact.onPrePersist();

        assertThat(fact.getCreatedAt()).isNotNull();
        assertThat(fact.getUpdatedAt()).isEqualTo(fact.getCreatedAt());
    }

    @Test
    void onPrePersistPreservesExistingTimestamps() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);
        Instant original = fact.getCreatedAt();

        fact.onPrePersist();

        assertThat(fact.getCreatedAt()).isEqualTo(original);
    }

    @Test
    void onPreUpdateRefreshesUpdatedAt() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);
        Instant before = fact.getUpdatedAt();

        fact.onPreUpdate();

        assertThat(fact.getUpdatedAt()).isAfterOrEqualTo(before);
    }

    @Test
    void constructorSetsCreatedAtAndUpdatedAtToSameInstant() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        assertThat(fact.getCreatedAt()).isEqualTo(fact.getUpdatedAt());
    }

    // ── Provenance fields ──────────────────────────────────────────

    @Test
    void constructorDefaultsProvenanceFields() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        assertThat(fact.getOriginAuthor()).isEqualTo("unknown");
        assertThat(fact.getExtractionMethod()).isEqualTo("unknown");
        assertThat(fact.getLastModifiedBy()).isNull();
        assertThat(fact.getExtractionSourceReference()).isNull();
        assertThat(fact.getForgottenBy()).isNull();
        assertThat(fact.getContentVersion()).isEqualTo(1);
    }

    @Test
    void provenanceSettersAndGetters() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        fact.setOriginAuthor("assistant");
        fact.setExtractionMethod("tool_extraction");
        fact.setLastModifiedBy("user");
        fact.setExtractionSourceReference("{\"conversationId\":\"c1\"}");
        fact.setForgottenBy("system");
        fact.setContentVersion(3);

        assertThat(fact.getOriginAuthor()).isEqualTo("assistant");
        assertThat(fact.getExtractionMethod()).isEqualTo("tool_extraction");
        assertThat(fact.getLastModifiedBy()).isEqualTo("user");
        assertThat(fact.getExtractionSourceReference())
                .isEqualTo("{\"conversationId\":\"c1\"}");
        assertThat(fact.getForgottenBy()).isEqualTo("system");
        assertThat(fact.getContentVersion()).isEqualTo(3);
    }

    // ── Domain mutation methods ──────────────────────────────────────

    @Test
    void forgetSetsForgottenFieldsAndActor() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        fact.forget(ActorType.USER);

        assertThat(fact.isForgotten()).isTrue();
        assertThat(fact.getForgottenAt()).isNotNull();
        assertThat(fact.getForgottenBy()).isEqualTo("user");
    }

    @Test
    void forgetByAssistantRecordsActor() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        fact.forget(ActorType.ASSISTANT);

        assertThat(fact.getForgottenBy()).isEqualTo("assistant");
    }

    @Test
    void forgetBySystemRecordsActor() {
        UserFact fact = new UserFact(
                "t1", "u1", "fact", "general", null, null, null);

        fact.forget(ActorType.SYSTEM);

        assertThat(fact.getForgottenBy()).isEqualTo("system");
    }

    @Test
    void updateContentIncrementsVersionAndRecordsModifier() {
        UserFact fact = new UserFact(
                "t1", "u1", "original", "general", null, null, null);

        boolean changed = fact.updateContent("updated", ActorType.USER);

        assertThat(changed).isTrue();
        assertThat(fact.getContent()).isEqualTo("updated");
        assertThat(fact.getContentVersion()).isEqualTo(2);
        assertThat(fact.getLastModifiedBy()).isEqualTo("user");
    }

    @Test
    void updateContentReturnsFalseWhenUnchanged() {
        UserFact fact = new UserFact(
                "t1", "u1", "same", "general", null, null, null);

        boolean changed = fact.updateContent("same", ActorType.USER);

        assertThat(changed).isFalse();
        assertThat(fact.getContentVersion()).isEqualTo(1);
        assertThat(fact.getLastModifiedBy()).isNull();
    }

    @Test
    void updateContentMultipleTimesIncrementsSequentially() {
        UserFact fact = new UserFact(
                "t1", "u1", "v1", "general", null, null, null);

        fact.updateContent("v2", ActorType.USER);
        fact.updateContent("v3", ActorType.ASSISTANT);

        assertThat(fact.getContentVersion()).isEqualTo(3);
        assertThat(fact.getLastModifiedBy()).isEqualTo("assistant");
    }

    private static void clearTimestamps(UserFact fact) throws Exception {
        for (String name : new String[]{"createdAt", "updatedAt"}) {
            Field f = UserFact.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(fact, null);
        }
    }
}
