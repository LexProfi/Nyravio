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

import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ExtractStage {

    private static final Logger log = LoggerFactory.getLogger(ExtractStage.class);

    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "txt", "md", "csv", "json", "xml", "html", "htm", "yaml", "yml",
            "toml", "ini", "cfg", "properties", "log", "svg", "css", "js",
            "ts", "java", "py", "rb", "go", "rs", "c", "cpp", "h", "sh"
    );

    private final ParseJobRepository parseJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final FileStorageService fileStorageService;
    private final DocumentExtractorClient extractorClient;
    private final IngestionProperties config;
    private final TransactionTemplate tx;

    ExtractStage(ParseJobRepository parseJobRepository,
                 FileUploadRepository fileUploadRepository,
                 FileStorageService fileStorageService,
                 DocumentExtractorClient extractorClient,
                 IngestionProperties config,
                 TransactionTemplate transactionTemplate) {
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.fileStorageService = fileStorageService;
        this.extractorClient = extractorClient;
        this.config = config;
        this.tx = transactionTemplate;
    }

    int processBatch() {
        List<ParseJob> claimed = tx.execute(status -> {
            List<ParseJob> pending = parseJobRepository.findRetryablePending(
                    JobStatus.PENDING, Instant.now(), config.batchSize());
            for (ParseJob job : pending) {
                job.markInProgress();
                parseJobRepository.save(job);
            }
            return pending;
        });

        int processed = 0;
        for (ParseJob job : claimed) {
            try {
                processJob(job);
                processed++;
            } catch (Exception e) {
                try {
                    handleJobError(job, e);
                } catch (Exception inner) {
                    log.error("Failed to record parse job failure: jobId={}", job.getId(), inner);
                }
            }
        }
        return processed;
    }

    private void processJob(ParseJob job) {
        FileUpload file = tx.execute(status ->
                fileUploadRepository.findByIdAndTenantId(job.getFileId(), job.getTenantId()).orElse(null));

        if (file == null || file.getStatus() != FileUploadStatus.READY) {
            failJob(job, "Source file unavailable");
            return;
        }

        if (isTextFile(file)) {
            extractText(job, file);
        } else {
            extractBinary(job, file);
        }
    }

    private void extractText(ParseJob job, FileUpload file) {
        Optional<byte[]> bytesOpt = fileStorageService.read(file.getStoragePath());
        if (bytesOpt.isEmpty()) {
            failJob(job, "File not found on disk");
            return;
        }

        String text = new String(bytesOpt.get(), StandardCharsets.UTF_8);
        if (text.isBlank()) {
            failJob(job, "Could not extract text — file is empty");
            return;
        }

        int gen = job.getGeneration();
        tx.executeWithoutResult(status -> {
            fileUploadRepository.findByIdAndTenantIdForUpdate(job.getFileId(), job.getTenantId());
            int updated = parseJobRepository.completeIfGeneration(
                    job.getId(), gen, text, Instant.now());
            if (updated == 0) {
                log.warn("Fenced write rejected for parse job {} — generation changed", job.getId());
                return;
            }
            fileUploadRepository.advanceIngestionStatusIfCurrent(
                    file.getId(), FileIngestionStatus.UPLOADED, FileIngestionStatus.PROCESSING);
        });

        log.debug("Text extraction completed: fileId={}, chars={}", file.getId(), text.length());
    }

    private void extractBinary(ParseJob job, FileUpload file) {
        Optional<byte[]> bytesOpt = fileStorageService.read(file.getStoragePath());
        if (bytesOpt.isEmpty()) {
            failJob(job, "File not found on disk");
            return;
        }

        // HTTP call to Tika — intentionally outside any DB transaction
        Optional<String> textOpt;
        try {
            textOpt = extractorClient.extract(
                    bytesOpt.get(), file.getOriginalFilename(), file.getContentType());
        } catch (Exception e) {
            throw new RuntimeException("Extractor call failed for "
                    + file.getContentType() + ": " + e.getMessage(), e);
        }

        if (textOpt.isEmpty()) {
            failJob(job, "Document extractor not configured — cannot process binary file: "
                    + file.getContentType());
            return;
        }

        String text = textOpt.get();
        if (text.isBlank()) {
            failJob(job, "Could not extract text — extractor returned empty result");
            return;
        }

        int gen = job.getGeneration();
        tx.executeWithoutResult(status -> {
            fileUploadRepository.findByIdAndTenantIdForUpdate(job.getFileId(), job.getTenantId());
            int updated = parseJobRepository.completeIfGeneration(
                    job.getId(), gen, text, Instant.now());
            if (updated == 0) {
                log.warn("Fenced write rejected for parse job {} — generation changed", job.getId());
                return;
            }
            fileUploadRepository.advanceIngestionStatusIfCurrent(
                    file.getId(), FileIngestionStatus.UPLOADED, FileIngestionStatus.PROCESSING);
        });

        log.debug("Binary extraction completed: fileId={}, chars={}", file.getId(), text.length());
    }

    private void handleJobError(ParseJob job, Exception e) {
        String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        if (IngestionExceptions.isTransient(e) && job.getRetryCount() < config.maxRetries()) {
            int idx = Math.min(job.getRetryCount(), 2);
            long[] delays = {5, 15, 45};
            Instant nextRetry = Instant.now().plusSeconds(delays[idx]);
            int gen = job.getGeneration();
            tx.executeWithoutResult(s -> {
                int updated = parseJobRepository.retryIfInProgress(job.getId(), gen, nextRetry);
                if (updated == 0) {
                    log.warn("Fenced retry rejected for parse job {} — generation changed", job.getId());
                }
            });
            log.info("Transient parse failure, scheduling retry {}/{}: jobId={}, error={}",
                    job.getRetryCount() + 1, config.maxRetries(),
                    job.getId(), message);
        } else {
            failJob(job, message);
        }
    }

    private void failJob(ParseJob job, String reason) {
        int gen = job.getGeneration();
        String bounded = reason != null && reason.length() > 2000 ? reason.substring(0, 2000) : reason;
        tx.executeWithoutResult(status -> {
            fileUploadRepository.findByIdAndTenantIdForUpdate(job.getFileId(), job.getTenantId());
            int updated = parseJobRepository.failIfGeneration(
                    job.getId(), gen, bounded, Instant.now());
            if (updated == 0) {
                log.warn("Fenced fail rejected for parse job {} — generation changed", job.getId());
                return;
            }

            fileUploadRepository.markIngestionFailedIfNotDone(job.getFileId(), job.getTenantId());
        });

        log.warn("Parse job failed: jobId={}, fileId={}, reason={}",
                job.getId(), job.getFileId(),
                reason != null ? reason.replace('\n', ' ').replace('\r', ' ') : null);
    }

    static boolean isTextFile(FileUpload file) {
        String contentType = file.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("text/")) {
            return true;
        }
        String filename = file.getOriginalFilename();
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot >= 0) {
                String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
                return TEXT_EXTENSIONS.contains(ext);
            }
        }
        return false;
    }
}
