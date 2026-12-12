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
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.IntSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;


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
    private final TenantProperties tenants;
    private final TenantRepository tenantRepository;
    private final TransactionTemplate tx;

    IngestionPipelineScheduler(ExtractStage extractStage,
                               BridgeStage bridgeStage,
                               IngestStage ingestStage,
                               ParseJobRepository parseJobRepository,
                               IngestJobRepository ingestJobRepository,
                               FileUploadRepository fileUploadRepository,
                               IngestionProperties config,
                               TenantProperties tenants,
                               TenantRepository tenantRepository,
                               TransactionTemplate tx) {
        this.extractStage = extractStage;
        this.bridgeStage = bridgeStage;
        this.ingestStage = ingestStage;
        this.parseJobRepository = parseJobRepository;
        this.ingestJobRepository = ingestJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.config = config;
        this.tenants = tenants;
        this.tenantRepository = tenantRepository;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.extract-initial-delay-ms:10000}")
    void runExtractStage() {
        forEachTenant("extract", () -> {
            int count = extractStage.processBatch();
            if (count > 0) {
                log.info("Extract stage processed {} job(s)", count);
            }
        });
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.bridge-initial-delay-ms:12000}")
    void runBridgeStage() {
        forEachTenant("bridge", () -> {
            int count = bridgeStage.processBatch();
            if (count > 0) {
                log.info("Bridge stage created {} ingest job(s)", count);
            }
        });
    }

    @Scheduled(fixedDelayString = "${nyravio.ingestion.tick-interval-ms:5000}",
               initialDelayString = "${nyravio.ingestion.ingest-initial-delay-ms:15000}")
    void runIngestStage() {
        forEachTenant("ingest", () -> {
            int count = ingestStage.processBatch();
            if (count > 0) {
                log.info("Ingest stage processed {} job(s)", count);
            }
        });
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void recoverStuckJobs() {
        forEachTenant("recovery", () -> {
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
        });
    }

    private void forEachTenant(String phase, Runnable action) {
        List<String> tenantIds = tenants.singleTenant()
                ? List.of(tenants.defaultId()) : tenantRepository.findIdsByStatus(TenantStatus.ACTIVE);
        String previous = TenantContext.get();
        for (String tenantId : tenantIds) {
            try {
                TenantContext.set(tenantId);
                action.run();
            } catch (Exception e) {
                log.warn("Ingestion {} failed for tenant {}", phase, tenantId, e);
            } finally {
                if (previous == null) {
                    TenantContext.clear();
                } else {
                    TenantContext.set(previous);
                }
            }
        }
    }

    private int failOverdueParseJobs(Instant cutoff) {
        int count = 0;
        String lastId = "";
        List<ParseJob> batch;
        do {
            batch = parseJobRepository.findStuckAfter(
                    JobStatus.IN_PROGRESS, cutoff, lastId,
                    PageRequest.of(0, MAX_RECOVERY_BATCH));
            if (batch.isEmpty()) break;
            lastId = batch.getLast().getId();
            for (ParseJob job : batch) {
                String msg = "Document processing exceeded maximum time limit ("
                        + config.maxDocumentProcessingTimeMinutes() + " minutes)";
                if (failAndMarkFile(job.getFileId(), job.getTenantId(),
                        () -> parseJobRepository.failIfInProgress(
                                job.getId(), job.getGeneration(), msg, Instant.now()))) {
                    log.warn("Failed overdue parse job: id={}, startedAt={}",
                            job.getId(), job.getStartedAt());
                    count++;
                }
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int failOverdueIngestJobs(Instant cutoff) {
        int count = 0;
        String lastId = "";
        List<IngestJob> batch;
        do {
            batch = ingestJobRepository.findStuckAfter(
                    JobStatus.IN_PROGRESS, cutoff, lastId,
                    PageRequest.of(0, MAX_RECOVERY_BATCH));
            if (batch.isEmpty()) break;
            lastId = batch.getLast().getId();
            for (IngestJob job : batch) {
                String msg = "Document processing exceeded maximum time limit ("
                        + config.maxDocumentProcessingTimeMinutes() + " minutes)";
                if (failAndMarkFile(job.getFileId(), job.getTenantId(),
                        () -> ingestJobRepository.failIfInProgress(
                                job.getId(), job.getGeneration(), msg, Instant.now()))) {
                    log.warn("Failed overdue ingest job: id={}, startedAt={}",
                            job.getId(), job.getStartedAt());
                    count++;
                }
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int recoverStuckParseJobs(Instant cutoff) {
        int count = 0;
        String lastId = "";
        List<ParseJob> batch;
        do {
            batch = parseJobRepository.findStuckAfter(
                    JobStatus.IN_PROGRESS, cutoff, lastId,
                    PageRequest.of(0, MAX_RECOVERY_BATCH));
            if (batch.isEmpty()) break;
            lastId = batch.getLast().getId();
            for (ParseJob job : batch) {
                if (job.getResetCount() < config.stuckJobMaxResets()) {
                    int updated = parseJobRepository.resetIfInProgress(
                            job.getId(), job.getGeneration());
                    if (updated > 0) {
                        log.info("Reset stuck parse job: id={}, resetCount={}",
                                job.getId(), job.getResetCount() + 1);
                        count++;
                    }
                } else {
                    String msg = "Stuck job exceeded retry limit after "
                            + config.stuckJobMaxResets() + " resets";
                    if (failAndMarkFile(job.getFileId(), job.getTenantId(),
                            () -> parseJobRepository.failIfInProgress(
                                    job.getId(), job.getGeneration(), msg, Instant.now()))) {
                        log.warn("Failed stuck parse job (max resets): id={}", job.getId());
                        count++;
                    }
                }
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private int recoverStuckIngestJobs(Instant cutoff) {
        int count = 0;
        String lastId = "";
        List<IngestJob> batch;
        do {
            batch = ingestJobRepository.findStuckAfter(
                    JobStatus.IN_PROGRESS, cutoff, lastId,
                    PageRequest.of(0, MAX_RECOVERY_BATCH));
            if (batch.isEmpty()) break;
            lastId = batch.getLast().getId();
            for (IngestJob job : batch) {
                if (job.getResetCount() < config.stuckJobMaxResets()) {
                    int updated = ingestJobRepository.resetIfInProgress(
                            job.getId(), job.getGeneration());
                    if (updated > 0) {
                        log.info("Reset stuck ingest job: id={}, resetCount={}",
                                job.getId(), job.getResetCount() + 1);
                        count++;
                    }
                } else {
                    String msg = "Stuck job exceeded retry limit after "
                            + config.stuckJobMaxResets() + " resets";
                    if (failAndMarkFile(job.getFileId(), job.getTenantId(),
                            () -> ingestJobRepository.failIfInProgress(
                                    job.getId(), job.getGeneration(), msg, Instant.now()))) {
                        log.warn("Failed stuck ingest job (max resets): id={}", job.getId());
                        count++;
                    }
                }
            }
        } while (batch.size() == MAX_RECOVERY_BATCH);
        return count;
    }

    private boolean failAndMarkFile(String fileId, String tenantId, IntSupplier failJob) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            fileUploadRepository.findByIdAndTenantIdForUpdate(fileId, tenantId);
            if (failJob.getAsInt() == 0) {
                return false;
            }
            fileUploadRepository.markIngestionFailedIfNotDone(fileId, tenantId);
            return true;
        }));
    }
}
