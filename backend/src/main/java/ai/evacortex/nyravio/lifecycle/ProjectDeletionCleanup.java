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

import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.CorpusRepository;
import ai.evacortex.nyravio.memory.MemoryFactVectorRepository;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectReferenceCleanup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProjectDeletionCleanup implements ProjectReferenceCleanup {
    private final ThreadRepository threads;
    private final ai.evacortex.nyravio.chat.SharingService sharing;
    private final CorpusRepository corpora;
    private final UserFactRepository facts;
    private final MemoryFactVectorRepository vectors;

    ProjectDeletionCleanup(ThreadRepository threads, CorpusRepository corpora,
                           UserFactRepository facts, MemoryFactVectorRepository vectors,
                           ai.evacortex.nyravio.chat.SharingService sharing) {
        this.sharing = sharing;
        this.threads = threads;
        this.corpora = corpora;
        this.facts = facts;
        this.vectors = vectors;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void memberRemoved(Project project, String userId, String actorId) {
        sharing.terminate(project.getTenantId(), userId, project.getId(), actorId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Project project) {
        String id = project.getId();
        String tenant = project.getTenantId();
        sharing.terminate(tenant, null, id, null);
        threads.clearProjectId(id, tenant);
        corpora.reclaimProjectCorpora(id, tenant);
        facts.forgetByProjectId(id, tenant);
        vectors.deleteProjectVectors(id, tenant);
    }
}
