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

import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


/**
 * Drives the three-stage document ingestion pipeline on a fixed tick.
 *
 * <p>Extract, bridge and ingest stages run every 5 seconds with staggered
 * initial delays (10s, 12s, 15s) to avoid startup collision. A separate
 * stuck-job recovery sweep runs every 60 seconds.
 */
@Component
class IngestionPipelineScheduler {

    private static final Logger log = LoggerFactory.getLogger(IngestionPipelineScheduler.class);
    private static final int MAX_RECOVERY_BATCH = 500;

    private final ExtractStage extractStage;
    private final BridgeStage bridgeStage;
    private final IngestStage ingestStage;
    private final ParseJobRepository parseJobRepository;
    private final IngestJobRepository ingestJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final IngestionProperties config;

    IngestionPipelineScheduler(ExtractStage extractStage,
                               BridgeStage bridgeStage,
                               IngestStage ingestStage,
                               ParseJobRepository parseJobRepository,
                               IngestJobRepository ingestJobRepository,
                               FileUploadRepository fileUploadRepository,
                               IngestionProperties config) {
        this.extractStage = extractStage;
        this.bridgeStage = bridgeStage;
        this.ingestStage = ingestStage;
        this.parseJobRepository = parseJobRepository;
        this.ingestJobRepository = ingestJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.config = config;
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.extract-initial-delay-ms:10000}")
    void runExtractStage() {
        try {
            int count = extractStage.processBatch();
            if (count > 0) {
                log.info("Extract stage processed {} job(s)", count);
            }
        } catch (Exception e) {
            log.warn("Extract stage tick failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.bridge-initial-delay-ms:12000}")
    void runBridgeStage() {
        try {
            int count = bridgeStage.processBatch();
            if (count > 0) {
                log.info("Bridge stage created {} ingest job(s)", count);
            }
        } catch (Exception e) {
            log.warn("Bridge stage tick failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.ingest-initial-delay-ms:15000}")
    void runIngestStage() {
        try {
            int count = ingestStage.processBatch();
            if (count > 0) {
                log.info("Ingest stage processed {} job(s)", count);
            }
        } catch (Exception e) {
            log.warn("Ingest stage tick failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void recoverStuckJobs() {
        try {
            // Phase 1: fail jobs exceeding max document processing time
            Instant processingCutoff = Instant.now().minus(
                    config.maxDocumentProcessingTimeMinutes(), ChronoUnit.MINUTES);
            int overdue = failOverdueParseJobs(processingCutoff)
                    + failOverdueIngestJobs(processingCutoff);
            if (overdue > 0) {
                log.info("Processing time enforcement: failed {} overdue job(s)", overdue);
            }

            // Phase 2: reset stuck jobs (started but not finished within stuckJobTimeout)
            Instant stuckCutoff = Instant.now().minus(
                    config.stuckJobTimeoutMinutes(), ChronoUnit.MINUTES);
            int recovered = recoverStuckParseJobs(stuckCutoff)
                    + recoverStuckIngestJobs(stuckCutoff);
            if (recovered > 0) {
                log.info("Stuck job recovery: reset {} job(s)", recovered);
            }
        } catch (Exception e) {
            log.warn("Stuck job recovery failed: {}", e.getMessage());
        }
    }

    /**
     * Drain loop: processed jobs change state away from IN_PROGRESS,
     * so always querying page 0 progresses to completion. Progress guard
     * breaks out if no job was updated in a batch (generation conflicts
     * on every row would otherwise loop forever).
     */
    private int failOverdueParseJobs(Instant cutoff) {
        int count = 0;
        List<ParseJob> batch;
        do {
            batch = parseJobRepository
                    .findByStatusAndStartedAtBefore(JobStatus.IN_PROGRESS, cutoff,
                            PageRequest.of(0, MAX_RECOVERY_BATCH));
            int batchProgress = 0;
            for (ParseJob job : batch) {
                String msg = "Document processing exceeded maximum time limit ("
                        + config.maxDocumentProcessingTimeMinutes() + " minutes)";
                int updated = parseJobRepository.failIfInProgress(
                        job.getId(), job.getGeneration(), msg, Instant.now());
                if (updated > 0) {
                    markFileIngestionFailed(job.getFileId(), job.getTenantId());
                    log.warn("Failed overdue parse job: id={}, startedAt={}",
                            job.getId(), job.getStartedAt());
                    count++;
                    batchProgress++;
                }
            }
            if (!batch.isEmpty() && batchProgress == 0) {
                log.warn("No progress in overdue parse job batch ({} candidates, 0 updated) — breaking",
                        batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int failOverdueIngestJobs(Instant cutoff) {
        int count = 0;
        List<IngestJob> batch;
        do {
            batch = ingestJobRepository
                    .findByStatusAndStartedAtBefore(JobStatus.IN_PROGRESS, cutoff,
                            PageRequest.of(0, MAX_RECOVERY_BATCH));
            int batchProgress = 0;
            for (IngestJob job : batch) {
                String msg = "Document processing exceeded maximum time limit ("
                        + config.maxDocumentProcessingTimeMinutes() + " minutes)";
                int updated = ingestJobRepository.failIfInProgress(
                        job.getId(), job.getGeneration(), msg, Instant.now());
                if (updated > 0) {
                    markFileIngestionFailed(job.getFileId(), job.getTenantId());
                    log.warn("Failed overdue ingest job: id={}, startedAt={}",
                            job.getId(), job.getStartedAt());
                    count++;
                    batchProgress++;
                }
            }
            if (!batch.isEmpty() && batchProgress == 0) {
                log.warn("No progress in overdue ingest job batch ({} candidates, 0 updated) — breaking",
                        batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int recoverStuckParseJobs(Instant cutoff) {
        int count = 0;
        List<ParseJob> batch;
        do {
            batch = parseJobRepository
                    .findByStatusAndStartedAtBefore(JobStatus.IN_PROGRESS, cutoff,
                            PageRequest.of(0, MAX_RECOVERY_BATCH));
            int batchProgress = 0;
            for (ParseJob job : batch) {
                if (job.getResetCount() < config.stuckJobMaxResets()) {
                    int updated = parseJobRepository.resetIfInProgress(
                            job.getId(), job.getGeneration());
                    if (updated > 0) {
                        log.info("Reset stuck parse job: id={}, resetCount={}",
                                job.getId(), job.getResetCount() + 1);
                        count++;
                        batchProgress++;
                    }
                } else {
                    String msg = "Stuck job exceeded retry limit after "
                            + config.stuckJobMaxResets() + " resets";
                    int updated = parseJobRepository.failIfInProgress(
                            job.getId(), job.getGeneration(), msg, Instant.now());
                    if (updated > 0) {
                        markFileIngestionFailed(job.getFileId(), job.getTenantId());
                        log.warn("Failed stuck parse job (max resets): id={}", job.getId());
                        count++;
                        batchProgress++;
                    }
                }
            }
            if (!batch.isEmpty() && batchProgress == 0) {
                log.warn("No progress in stuck parse job batch ({} candidates, 0 updated) — breaking",
                        batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int recoverStuckIngestJobs(Instant cutoff) {
        int count = 0;
        List<IngestJob> batch;
        do {
            batch = ingestJobRepository
                    .findByStatusAndStartedAtBefore(JobStatus.IN_PROGRESS, cutoff,
                            PageRequest.of(0, MAX_RECOVERY_BATCH));
            int batchProgress = 0;
            for (IngestJob job : batch) {
                if (job.getResetCount() < config.stuckJobMaxResets()) {
                    int updated = ingestJobRepository.resetIfInProgress(
                            job.getId(), job.getGeneration());
                    if (updated > 0) {
                        log.info("Reset stuck ingest job: id={}, resetCount={}",
                                job.getId(), job.getResetCount() + 1);
                        count++;
                        batchProgress++;
                    }
                } else {
                    String msg = "Stuck job exceeded retry limit after "
                            + config.stuckJobMaxResets() + " resets";
                    int updated = ingestJobRepository.failIfInProgress(
                            job.getId(), job.getGeneration(), msg, Instant.now());
                    if (updated > 0) {
                        markFileIngestionFailed(job.getFileId(), job.getTenantId());
                        log.warn("Failed stuck ingest job (max resets): id={}", job.getId());
                        count++;
                        batchProgress++;
                    }
                }
            }
            if (!batch.isEmpty() && batchProgress == 0) {
                log.warn("No progress in stuck ingest job batch ({} candidates, 0 updated) — breaking",
                        batch.size());
                break;
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private void markFileIngestionFailed(String fileId, String tenantId) {
        fileUploadRepository.markIngestionFailedIfNotDone(fileId, tenantId);
    }
}
