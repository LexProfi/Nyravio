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
package ai.evacortex.nyravio.lifecycle;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import org.springframework.jdbc.core.JdbcTemplate;
import ai.evacortex.nyravio.corpus.VectorIndex;
import ai.evacortex.nyravio.memory.MemoryFactVectorRepository;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import org.junit.jupiter.api.Test;

class ProjectDeletionCleanupTest {
    @Test
    void releasesReferencesInOrderForTheLockedProjectsTenant() {
        var db = mock(JdbcTemplate.class);
        var index = mock(VectorIndex.class);
        var facts = mock(UserFactRepository.class);
        var vectors = mock(MemoryFactVectorRepository.class);
        var project = new Project("tenant", "owner", "Project", null);

        new ProjectDeletionCleanup(db, index, facts, vectors, mock(ai.evacortex.nyravio.chat.SharingService.class)).release(project);

        var order = inOrder(db, index, facts, vectors);
        order.verify(db).update(org.mockito.ArgumentMatchers.contains("update chat_threads set archived=true"),
                org.mockito.ArgumentMatchers.eq("tenant"), org.mockito.ArgumentMatchers.eq(project.getId()));
        order.verify(db).queryForList(org.mockito.ArgumentMatchers.contains("from corpora"),
                org.mockito.ArgumentMatchers.eq(String.class), org.mockito.ArgumentMatchers.eq("tenant"),
                org.mockito.ArgumentMatchers.eq(project.getId()));
        order.verify(facts).forgetByProjectId(project.getId(), "tenant");
        order.verify(vectors).deleteProjectVectors(project.getId(), "tenant");
    }
}
