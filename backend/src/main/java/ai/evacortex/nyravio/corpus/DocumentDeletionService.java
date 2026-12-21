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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.UploadDeletion;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentDeletionService implements UploadDeletion {
    private final FileUploadRepository files;
    private final DocumentChunkRepository chunks;
    private final IngestJobRepository ingestJobs;
    private final ParseJobRepository parseJobs;
    private final VectorIndex index;

    public DocumentDeletionService(FileUploadRepository files, DocumentChunkRepository chunks,
                                   IngestJobRepository ingestJobs, ParseJobRepository parseJobs,
                                   VectorIndex index) {
        this.files = files;
        this.chunks = chunks;
        this.ingestJobs = ingestJobs;
        this.parseJobs = parseJobs;
        this.index = index;
    }

    /** Caller holds the file row lock from authorization through commit. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteLockedFile(FileUpload file) {
        String fileId = file.getId();
        String tenantId = file.getTenantId();
        chunks.deleteAllByFileId(fileId, tenantId);
        ingestJobs.deleteByFileAndTenant(fileId, tenantId);
        parseJobs.deleteByFileAndTenant(fileId, tenantId);
        file.assignToCorpus(null);
        file.markDeleted();
        files.save(file);
        index.afterFileChunksDeleted(fileId);
    }
}
