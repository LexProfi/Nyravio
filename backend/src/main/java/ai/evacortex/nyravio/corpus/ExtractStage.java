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

import ai.evacortex.nyravio.startup.ExternalServiceUrlProperties;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
    private final ExternalServiceUrlProperties serviceUrls;
    private final IngestionProperties config;

    ExtractStage(ParseJobRepository parseJobRepository,
                 FileUploadRepository fileUploadRepository,
                 FileStorageService fileStorageService,
                 ExternalServiceUrlProperties serviceUrls,
                 IngestionProperties config) {
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.fileStorageService = fileStorageService;
        this.serviceUrls = serviceUrls;
        this.config = config;
    }

    @Transactional
    int processBatch() {
        List<ParseJob> pending = parseJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, config.batchSize()));

        int processed = 0;
        for (ParseJob job : pending) {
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
        job.markInProgress();
        parseJobRepository.save(job);

        Optional<FileUpload> fileOpt = fileUploadRepository.findById(job.getFileId());
        if (fileOpt.isEmpty()) {
            failJob(job, "File record not found");
            return;
        }
        FileUpload file = fileOpt.get();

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

        job.markCompleted(text);
        parseJobRepository.save(job);

        file.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        fileUploadRepository.save(file);

        log.debug("Text extraction completed: fileId={}, chars={}", file.getId(), text.length());
    }

    private void extractBinary(ParseJob job, FileUpload file) {
        if (serviceUrls.extractorUrl() == null || serviceUrls.extractorUrl().isBlank()) {
            failJob(job, "Document extractor not configured — cannot process binary file: "
                    + file.getContentType());
            return;
        }

        // Binary extraction via external service will be implemented when the
        // extractor integration is ready. For now, fail with a clear message.
        failJob(job, "Binary document extraction not yet available for: "
                + file.getContentType());
    }

    private void handleJobError(ParseJob job, Exception e) {
        String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        if (isTransient(e) && job.getRetryCount() < config.maxRetries()) {
            job.incrementRetryCount();
            parseJobRepository.save(job);
            log.info("Transient parse failure, scheduling retry {}/{}: jobId={}, error={}",
                    job.getRetryCount(), config.maxRetries(), job.getId(), message);
        } else {
            failJob(job, message);
        }
    }

    static boolean isTransient(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (cause instanceof IOException
                    || cause instanceof UncheckedIOException
                    || cause instanceof TimeoutException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private void failJob(ParseJob job, String reason) {
        job.markFailed(reason);
        parseJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.markIngestionFailed();
            fileUploadRepository.save(file);
        });

        log.warn("Parse job failed: jobId={}, fileId={}, reason={}",
                job.getId(), job.getFileId(), reason);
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
