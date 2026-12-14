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
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class BridgeStage {

    private static final Logger log = LoggerFactory.getLogger(BridgeStage.class);

    private final ParseJobRepository parseJobRepository;
    private final IngestJobRepository ingestJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final IngestionProperties config;

    BridgeStage(ParseJobRepository parseJobRepository,
                IngestJobRepository ingestJobRepository,
                FileUploadRepository fileUploadRepository,
                IngestionProperties config) {
        this.parseJobRepository = parseJobRepository;
        this.ingestJobRepository = ingestJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.config = config;
    }

    @Transactional
    int processBatch() {
        List<ParseJob> completed = parseJobRepository.findUnbridgedByStatus(
                JobStatus.COMPLETED, PageRequest.of(0, config.batchSize()));

        int created = 0;
        for (ParseJob parseJob : completed.stream()
                .sorted(Comparator.comparing(ParseJob::getFileId)).toList()) {
            try {
                if (bridgeJob(parseJob)) {
                    created++;
                }
            } catch (Exception e) {
                log.warn("Bridge stage error for parseJob={}: {}",
                        parseJob.getId(), Objects.toString(e.getMessage(), "unknown error"));
            }
        }
        return created;
    }

    private boolean bridgeJob(ParseJob parseJob) {
        Optional<FileUpload> fileOpt = fileUploadRepository
                .findByIdAndTenantIdForUpdate(parseJob.getFileId(), parseJob.getTenantId());
        if (fileOpt.isEmpty()) {
            log.warn("Bridge: file record not found for parseJob={}", parseJob.getId());
            return false;
        }
        FileUpload file = fileOpt.get();

        if (file.getStatus() != FileUploadStatus.READY || file.getCorpusId() == null
                || !parseJobRepository.existsByIdAndStatusAndGeneration(
                        parseJob.getId(), JobStatus.COMPLETED, parseJob.getGeneration())) {
            return false;
        }

        if (ingestJobRepository.existsByFileId(file.getId())) {
            return false;
        }

        IngestJob ingestJob = new IngestJob(
                file.getTenantId(), file.getId(), file.getCorpusId());
        ingestJobRepository.save(ingestJob);

        log.debug("Ingest job created: jobId={}, fileId={}, corpusId={}",
                ingestJob.getId(), file.getId(), file.getCorpusId());
        return true;
    }
}
