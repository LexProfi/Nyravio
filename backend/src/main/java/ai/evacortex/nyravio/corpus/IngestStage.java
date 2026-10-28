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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ingest stage of the document ingestion pipeline.
 *
 * <p>In IT-098 this stage is a pass-through: it marks ingest jobs as completed
 * and advances the file status to INDEXED. Actual chunking and vector encoding
 * will be added in IT-099 (chunking engine) and IT-100 (embedding adapter +
 * pgvector storage).
 */
@Component
class IngestStage {

    private static final Logger log = LoggerFactory.getLogger(IngestStage.class);

    private final IngestJobRepository ingestJobRepository;
    private final ParseJobRepository parseJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final IngestionProperties config;

    IngestStage(IngestJobRepository ingestJobRepository,
                ParseJobRepository parseJobRepository,
                FileUploadRepository fileUploadRepository,
                IngestionProperties config) {
        this.ingestJobRepository = ingestJobRepository;
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.config = config;
    }

    @Transactional
    int processBatch() {
        List<IngestJob> pending = ingestJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, config.batchSize()));

        int processed = 0;
        for (IngestJob job : pending) {
            try {
                processJob(job);
                processed++;
            } catch (Exception e) {
                try {
                    failJob(job, Objects.toString(e.getMessage(), e.getClass().getSimpleName()));
                } catch (Exception inner) {
                    log.error("Failed to record ingest job failure: jobId={}", job.getId(), inner);
                }
            }
        }
        return processed;
    }

    private void processJob(IngestJob job) {
        job.markInProgress();
        ingestJobRepository.save(job);

        Optional<ParseJob> parseJobOpt = parseJobRepository.findByFileId(job.getFileId());
        if (parseJobOpt.isEmpty()) {
            failJob(job, "Parse job not found for file");
            return;
        }
        ParseJob parseJob = parseJobOpt.get();

        if (parseJob.getStatus() == JobStatus.FAILED) {
            failJob(job, "Upstream parse job failed: "
                    + (parseJob.getErrorMessage() != null
                    ? parseJob.getErrorMessage() : "unknown error"));
            return;
        }

        if (parseJob.getExtractedText() == null || parseJob.getExtractedText().isBlank()) {
            failJob(job, "No extracted text available");
            return;
        }

        // IT-098: pass-through — document text is stored on the parse job.
        // Chunking (IT-099) and vector encoding (IT-100) will be added here.
        job.markCompleted();
        ingestJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.advanceIngestionStatus(FileIngestionStatus.INDEXED);
            fileUploadRepository.save(file);
        });

        log.debug("Ingest completed (pass-through): fileId={}, corpusId={}",
                job.getFileId(), job.getCorpusId());
    }

    private void failJob(IngestJob job, String reason) {
        job.markFailed(reason);
        ingestJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.markIngestionFailed();
            fileUploadRepository.save(file);
        });

        log.warn("Ingest job failed: jobId={}, fileId={}, reason={}",
                job.getId(), job.getFileId(), reason);
    }
}
