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

import org.springframework.jdbc.core.JdbcTemplate;
import ai.evacortex.nyravio.corpus.VectorIndex;
import ai.evacortex.nyravio.memory.MemoryFactVectorRepository;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectReferenceCleanup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProjectDeletionCleanup implements ProjectReferenceCleanup {
    private final JdbcTemplate db;
    private final ai.evacortex.nyravio.chat.SharingService sharing;
    private final VectorIndex index;
    private final UserFactRepository facts;
    private final MemoryFactVectorRepository vectors;

    ProjectDeletionCleanup(JdbcTemplate db, VectorIndex index,
                           UserFactRepository facts, MemoryFactVectorRepository vectors,
                           ai.evacortex.nyravio.chat.SharingService sharing) {
        this.sharing = sharing;
        this.db = db;
        this.index = index;
        this.facts = facts;
        this.vectors = vectors;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void archived(Project project) {
        sharing.terminate(project.getTenantId(), null, project.getId(), project.getOwnerId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void memberRemoved(Project project, String userId, String actorId) {
        sharing.terminate(project.getTenantId(), userId, project.getId(), actorId);
        db.update("update corpus_bindings set granted_by=null where tenant_id=? and project_id=? and granted_by=?",
                project.getTenantId(), project.getId(), userId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Project project) {
        String id = project.getId();
        String tenant = project.getTenantId();
        sharing.terminate(tenant, null, id, null);
        // Retain the scope identifier on private history. Detaching would expose
        // messages derived from project knowledge in the personal workspace.
        db.update("update chat_messages set embedding=null where tenant_id=? and thread_id in "
                + "(select id from chat_threads where tenant_id=? and project_id=?)", tenant, tenant, id);
        db.update("update chat_threads set archived=true where tenant_id=? and project_id=?", tenant, id);
        withdrawCollections(tenant, id);
        facts.forgetByProjectId(id, tenant);
        vectors.deleteProjectVectors(id, tenant);
    }

    private void withdrawCollections(String tenant, String project) {
        String scope = " (select id from corpora where tenant_id=? and project_id=? and scope='PROJECT_PRIVATE')";
        var ids = db.queryForList("select id from corpora where tenant_id=? and project_id=? "
                + "and scope='PROJECT_PRIVATE' order by id for update", String.class, tenant, project);
        if (ids.isEmpty()) return;
        // Match the file locks used by ingestion before withdrawing derived rows.
        db.query("select id from file_uploads where tenant_id=? and corpus_id in" + scope
                + " order by id for update", (org.springframework.jdbc.core.RowCallbackHandler) rs -> {},
                tenant, tenant, project);
        db.update("delete from parse_jobs where tenant_id=? and file_id in "
                + "(select id from file_uploads where tenant_id=? and corpus_id in" + scope + ")",
                tenant, tenant, tenant, project);
        db.update("delete from document_chunks where tenant_id=? and corpus_id in" + scope, tenant, tenant, project);
        db.update("delete from ingest_jobs where tenant_id=? and corpus_id in" + scope, tenant, tenant, project);
        db.update("delete from corpus_bindings where tenant_id=? and corpus_id in" + scope, tenant, tenant, project);
        db.update("update file_uploads set status='DELETED', deleted_at=current_timestamp "
                + "where tenant_id=? and deleted_at is null and corpus_id in" + scope, tenant, tenant, project);
        db.update("update corpora set enabled=false where id in" + scope, tenant, project);
        ids.forEach(index::afterCorpusChunksDeleted);
    }
}
