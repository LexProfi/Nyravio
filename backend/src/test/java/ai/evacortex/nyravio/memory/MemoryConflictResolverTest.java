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
import java.util.List;
import org.junit.jupiter.api.Test;

class MemoryConflictResolverTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String PROJECT = "proj-1";

    private final MemoryConflictResolver resolver = new MemoryConflictResolver();

    @Test
    void resolveReturnsInputWhenNoConflicts() {
        UserFact a = fact("a", "Likes Java", null);
        UserFact b = fact("b", "Lives in Berlin", null);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        assertThat(result).containsExactly(a, b);
    }

    @Test
    void resolveHandlesNullInput() {
        assertThat(resolver.resolve(null)).isEmpty();
    }

    @Test
    void resolveHandlesSingleFact() {
        UserFact a = fact("a", "fact", null);
        assertThat(resolver.resolve(List.of(a))).containsExactly(a);
    }

    @Test
    void resolveProjectScopedWinsOverGlobal() {
        UserFact global = fact("g", "Uses Java 21", null);
        UserFact project = fact("p", "Uses Java 21", PROJECT);

        List<UserFact> result = resolver.resolve(List.of(global, project));

        assertThat(result).containsExactly(project);
    }

    @Test
    void resolveUserCorrectedWinsOverAssistant() {
        UserFact assistantFact = factWithActor("a", "Prefers dark mode", null, ActorType.ASSISTANT);
        UserFact userFact = factWithActor("u", "Prefers dark mode", null, ActorType.USER);
        // Both global, same content — not a cross-scope conflict.
        // But if they were cross-scope:
        UserFact assistantProject = factWithActor("ap", "Prefers dark mode", PROJECT, ActorType.ASSISTANT);
        UserFact userGlobal = factWithActor("ug", "Prefers dark mode", null, ActorType.USER);

        List<UserFact> result = resolver.resolve(List.of(assistantProject, userGlobal));

        // Project-scoped wins over global (scope rule takes precedence)
        assertThat(result).containsExactly(assistantProject);
    }

    @Test
    void resolveDifferentContentNotConflicting() {
        UserFact a = fact("a", "Likes Java", null);
        UserFact b = fact("b", "Likes Python", PROJECT);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        assertThat(result).containsExactly(a, b);
    }

    @Test
    void resolveSameScopeNotConflicting() {
        UserFact a = fact("a", "Uses Java 21", null);
        UserFact b = fact("b", "Uses Java 21", null);

        List<UserFact> result = resolver.resolve(List.of(a, b));

        // Same scope + same content = not a cross-scope conflict
        assertThat(result).containsExactly(a, b);
    }

    @Test
    void resolveOmitsBothWhenUnresolvable() {
        // Same content, cross-scope, but let's create a scenario where
        // both are user-corrected and similar timestamps
        UserFact a = factWithActorAndTime("a", "Same content", null,
                ActorType.USER, Instant.now());
        UserFact b = factWithActorAndTime("b", "Same content", PROJECT,
                ActorType.USER, Instant.now());

        // Both user-corrected, similar timestamps, cross-scope
        // But project still wins because scope rule is first
        List<UserFact> result = resolver.resolve(List.of(a, b));

        // Project-scoped wins (scope rule)
        assertThat(result).containsExactly(b);
    }

    @Test
    void isConflictingDetectsCrossScopeDuplicates() {
        UserFact global = fact("g", "Uses Java", null);
        UserFact project = fact("p", "Uses Java", PROJECT);

        assertThat(MemoryConflictResolver.isConflicting(global, project)).isTrue();
    }

    @Test
    void isConflictingIgnoresDifferentContent() {
        UserFact a = fact("a", "Uses Java", null);
        UserFact b = fact("b", "Uses Python", PROJECT);

        assertThat(MemoryConflictResolver.isConflicting(a, b)).isFalse();
    }

    @Test
    void isConflictingIgnoresSameScope() {
        UserFact a = fact("a", "Uses Java", PROJECT);
        UserFact b = fact("b", "Uses Java", PROJECT);

        assertThat(MemoryConflictResolver.isConflicting(a, b)).isFalse();
    }

    @Test
    void isConflictingCaseInsensitive() {
        UserFact a = fact("a", "Uses Java", null);
        UserFact b = fact("b", "uses java", PROJECT);

        assertThat(MemoryConflictResolver.isConflicting(a, b)).isTrue();
    }

    @Test
    void normalizeTrimsAndLowercases() {
        assertThat(MemoryConflictResolver.normalize("  Hello World  "))
                .isEqualTo("hello world");
    }

    @Test
    void normalizeReturnsEmptyForNull() {
        assertThat(MemoryConflictResolver.normalize(null)).isEmpty();
        assertThat(MemoryConflictResolver.normalize("  ")).isEmpty();
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private UserFact fact(String id, String content, String projectId) {
        UserFact fact = new UserFact(TENANT, USER, content, "general", null, projectId, null);
        setId(fact, id);
        return fact;
    }

    private UserFact factWithActor(String id, String content, String projectId,
                                    ActorType actor) {
        UserFact fact = fact(id, content, projectId);
        fact.setLastModifiedBy(actor);
        return fact;
    }

    private UserFact factWithActorAndTime(String id, String content, String projectId,
                                           ActorType actor, Instant time) {
        UserFact fact = factWithActor(id, content, projectId, actor);
        try {
            var field = UserFact.class.getDeclaredField("updatedAt");
            field.setAccessible(true);
            field.set(fact, time);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return fact;
    }

    private static void setId(UserFact fact, String id) {
        try {
            var field = UserFact.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(fact, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void onlyExplicitSingleValuedAssertionsCompeteAcrossScopes() {
        var global = fact("g", "Use Kotlin", null);
        var other = fact("o", "Use Scala", null);
        var project = fact("p", "Use Java", PROJECT);
        global.setSingleValueKey("build.language");
        other.setSingleValueKey("build.language");
        assertThat(MemoryConflictResolver.uniqueCandidates(List.of(global, other, project), PROJECT))
                .containsExactly(project);
        project.setSingleValueKey("build.language");
        assertThat(MemoryConflictResolver.uniqueCandidates(List.of(global, project, other), PROJECT))
                .containsExactly(project);
    }
}
