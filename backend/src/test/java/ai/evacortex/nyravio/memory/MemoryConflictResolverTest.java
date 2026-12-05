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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

class MemoryConflictResolverTest {

    private final MemoryConflictResolver resolver = new MemoryConflictResolver();

    @Test
    void noConflicts_returnsAllFacts() {
        UserFact a = fact("f1", "preference", "User prefers dark mode", null);
        UserFact b = fact("f2", "identity", "User is a backend developer", null);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        assertThat(result).containsExactly(a, b);
    }

    @Test
    void projectScopedWinsOverGlobal() {
        UserFact global = fact("f1", "preference", "User prefers Python for scripting", null);
        UserFact project = fact("f2", "preference", "User prefers Rust for scripting", "proj-1");

        List<UserFact> result = resolver.resolve(List.of(global, project));

        assertThat(result).containsExactly(project);
    }

    @Test
    void userCorrectedWinsOverAssistant() {
        UserFact assistantFact = fact("f1", "preference", "User prefers light mode for coding", null);
        UserFact userFact = fact("f2", "preference", "User prefers dark mode for coding", null);
        userFact.setLastModifiedBy("user");

        List<UserFact> result = resolver.resolve(List.of(assistantFact, userFact));

        assertThat(result).containsExactly(userFact);
    }

    @Test
    void moreRecentWinsWhenSameAuthority() {
        UserFact older = fact("f1", "preference", "User prefers Java for backend work", null);
        setUpdatedAt(older, Instant.now().minus(1, ChronoUnit.HOURS));

        UserFact newer = fact("f2", "preference", "User prefers Kotlin for backend work", null);
        setUpdatedAt(newer, Instant.now());

        List<UserFact> result = resolver.resolve(List.of(older, newer));

        assertThat(result).containsExactly(newer);
    }

    @Test
    void unresolvableConflict_omitsBoth() {
        UserFact a = fact("f1", "preference", "User prefers Java for backend work", null);
        UserFact b = fact("f2", "preference", "User prefers Python for backend work", null);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        assertThat(result).isEmpty();
    }

    @Test
    void singleFact_returnedUnchanged() {
        UserFact a = fact("f1", "preference", "User prefers dark mode", null);

        List<UserFact> result = resolver.resolve(List.of(a));

        assertThat(result).containsExactly(a);
    }

    @Test
    void nullInput_returnsEmptyList() {
        assertThat(resolver.resolve(null)).isEmpty();
    }

    @Test
    void differentCategories_noConflict() {
        UserFact a = fact("f1", "preference", "User prefers Java", null);
        UserFact b = fact("f2", "identity", "User knows Java", null);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        assertThat(result).containsExactly(a, b);
    }

    @Test
    void isConflicting_sameCategory_highOverlap_true() {
        UserFact a = fact("f1", "preference", "User prefers Python for backend", null);
        UserFact b = fact("f2", "preference", "User prefers Java for backend", null);

        assertThat(MemoryConflictResolver.isConflicting(a, b)).isTrue();
    }

    @Test
    void isConflicting_sameCategory_lowOverlap_false() {
        UserFact a = fact("f1", "preference", "User prefers dark mode", null);
        UserFact b = fact("f2", "preference", "User likes eating sushi on fridays", null);

        assertThat(MemoryConflictResolver.isConflicting(a, b)).isFalse();
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private UserFact fact(String id, String category, String content, String projectId) {
        UserFact f = new UserFact("t1", "u1", content, category, null, projectId, null);
        try {
            var idField = UserFact.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(f, id);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        return f;
    }

    private void setUpdatedAt(UserFact f, Instant time) {
        try {
            var field = UserFact.class.getDeclaredField("updatedAt");
            field.setAccessible(true);
            field.set(f, time);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
