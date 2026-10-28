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

import ai.evacortex.nyravio.corpus.ChunkingConfigResolver.ResolvedChunkingConfig;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.util.ArrayList;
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
 * <p>For each pending ingest job: resolves the tenant's chunking configuration,
 * splits the extracted text into chunks using the configured strategy, persists
 * the chunks, and advances the file status to INDEXED.
 *
 * <p>Empty/whitespace-only chunks are discarded before persistence.
 * Vector encoding is deferred to IT-100 (embedding adapter + pgvector).
 */
@Component
class IngestStage {

    private static final Logger log = LoggerFactory.getLogger(IngestStage.class);

    private final IngestJobRepository ingestJobRepository;
    private final ParseJobRepository parseJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ChunkingConfigResolver chunkingConfigResolver;
    private final IngestionProperties config;

    IngestStage(IngestJobRepository ingestJobRepository,
                ParseJobRepository parseJobRepository,
                FileUploadRepository fileUploadRepository,
                DocumentChunkRepository documentChunkRepository,
                ChunkingConfigResolver chunkingConfigResolver,
                IngestionProperties config) {
        this.ingestJobRepository = ingestJobRepository;
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.chunkingConfigResolver = chunkingConfigResolver;
        this.config = config;
    }

    @Transactional
    int processBatch() {
        List<IngestJob> pending = ingestJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, config.batchSize()));

        int processed = 0;
        for (IngestJob job : pending) {
            try {
                if (processJob(job)) {
                    processed++;
                }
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

    /**
     * @return true if the job was completed or failed; false if deferred
     */
    private boolean processJob(IngestJob job) {
        job.markInProgress();
        ingestJobRepository.save(job);

        Optional<ParseJob> parseJobOpt = parseJobRepository.findByFileId(job.getFileId());
        if (parseJobOpt.isEmpty()) {
            failJob(job, "Parse job not found for file");
            return true;
        }
        ParseJob parseJob = parseJobOpt.get();

        if (parseJob.getStatus() == JobStatus.FAILED) {
            failJob(job, "Upstream parse job failed: "
                    + (parseJob.getErrorMessage() != null
                    ? parseJob.getErrorMessage() : "unknown error"));
            return true;
        }

        // If parse is still in progress or pending, defer — revert to PENDING
        // so the job is retried on the next tick (spec §3.9)
        if (parseJob.getStatus() != JobStatus.COMPLETED) {
            job.resetToPending();
            ingestJobRepository.save(job);
            log.debug("Ingest deferred — parse not yet complete: fileId={}", job.getFileId());
            return false;
        }

        String extractedText = parseJob.getExtractedText();
        if (extractedText == null || extractedText.isBlank()) {
            failJob(job, "No extracted text available");
            return true;
        }

        // Resolve per-tenant chunking config
        ResolvedChunkingConfig chunkConfig = chunkingConfigResolver.resolve(job.getTenantId());
        Chunker chunker = ChunkingConfigResolver.chunkerFor(chunkConfig.strategy());

        // Chunk the text
        List<TextChunk> chunks = chunker.chunk(
                extractedText, chunkConfig.chunkSize(), chunkConfig.chunkOverlap());

        if (chunks.isEmpty()) {
            failJob(job, "Chunking produced no non-empty chunks");
            return true;
        }

        // Delete any existing chunks for this file (re-ingestion idempotency)
        documentChunkRepository.deleteAllByFileId(job.getFileId());

        // Persist chunks in batch for performance
        List<DocumentChunk> entities = new ArrayList<>(chunks.size());
        for (TextChunk chunk : chunks) {
            entities.add(new DocumentChunk(
                    job.getTenantId(),
                    job.getFileId(),
                    job.getCorpusId(),
                    job.getId(),
                    chunk.index(),
                    chunk.content(),
                    chunk.charOffset(),
                    chunk.charLength()));
        }
        documentChunkRepository.saveAll(entities);

        // Mark job completed and advance file status
        job.markCompleted();
        ingestJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.advanceIngestionStatus(FileIngestionStatus.INDEXED);
            fileUploadRepository.save(file);
        });

        log.info("Ingest completed: fileId={}, corpusId={}, strategy={}, chunks={}",
                job.getFileId(), job.getCorpusId(), chunkConfig.strategy(), chunks.size());
        return true;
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
