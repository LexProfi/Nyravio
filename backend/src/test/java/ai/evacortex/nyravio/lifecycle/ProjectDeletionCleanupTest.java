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

import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.CorpusRepository;
import ai.evacortex.nyravio.memory.MemoryFactVectorRepository;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import org.junit.jupiter.api.Test;

class ProjectDeletionCleanupTest {
    @Test
    void releasesReferencesInOrderForTheLockedProjectsTenant() {
        var threads = mock(ThreadRepository.class);
        var corpora = mock(CorpusRepository.class);
        var facts = mock(UserFactRepository.class);
        var vectors = mock(MemoryFactVectorRepository.class);
        var project = new Project("tenant", "owner", "Project", null);

        new ProjectDeletionCleanup(threads, corpora, facts, vectors, mock(ai.evacortex.nyravio.chat.SharingService.class)).release(project);

        var order = inOrder(threads, corpora, facts, vectors);
        order.verify(threads).clearProjectId(project.getId(), "tenant");
        order.verify(corpora).reclaimProjectCorpora(project.getId(), "tenant");
        order.verify(facts).forgetByProjectId(project.getId(), "tenant");
        order.verify(vectors).deleteProjectVectors(project.getId(), "tenant");
    }
}
