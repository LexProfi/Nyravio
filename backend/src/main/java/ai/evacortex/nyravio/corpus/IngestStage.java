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
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ingest stage of the document ingestion pipeline.
 *
 * <p>For each pending ingest job: resolves the tenant's chunking configuration,
 * splits the extracted text into chunks using the configured strategy, encodes
 * each chunk into a dense embedding vector (when the embedding adapter is
 * configured), persists the chunks, and advances the file status to INDEXED.
 *
 * <p>Empty/whitespace-only chunks are discarded before persistence.
 * Per-chunk encoding failure is tolerated — failed chunks are stored
 * without an embedding vector (partial indexing).
 */
@Component
class IngestStage {

    private static final Logger log = LoggerFactory.getLogger(IngestStage.class);

    private final IngestJobRepository ingestJobRepository;
    private final ParseJobRepository parseJobRepository;
    private final FileUploadRepository fileUploadRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ChunkingConfigResolver chunkingConfigResolver;
    private final EmbeddingAdapterResolver embeddingAdapterResolver;
    private final VectorIndex vectorIndex;
    private final IngestionProperties config;
    private final EmbeddingProperties embeddingProperties;
    private final TransactionTemplate tx;

    IngestStage(IngestJobRepository ingestJobRepository,
                ParseJobRepository parseJobRepository,
                FileUploadRepository fileUploadRepository,
                DocumentChunkRepository documentChunkRepository,
                ChunkingConfigResolver chunkingConfigResolver,
                EmbeddingAdapterResolver embeddingAdapterResolver,
                VectorIndex vectorIndex,
                IngestionProperties config,
                EmbeddingProperties embeddingProperties,
                TransactionTemplate transactionTemplate) {
        this.ingestJobRepository = ingestJobRepository;
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.chunkingConfigResolver = chunkingConfigResolver;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.vectorIndex = vectorIndex;
        this.config = config;
        this.embeddingProperties = embeddingProperties;
        this.tx = transactionTemplate;
    }

    /**
     * Processes a batch of pending ingest jobs.  Each job runs in its own
     * short transaction for DB writes; the external embedding HTTP call is
     * intentionally outside the transaction to avoid holding DB connections
     * during network I/O.
     */
    int processBatch() {
        List<IngestJob> claimed = tx.execute(status -> {
            List<IngestJob> pending = ingestJobRepository.findRetryablePending(
                    JobStatus.PENDING, Instant.now(), config.batchSize());
            for (IngestJob job : pending) {
                job.markInProgress();
                ingestJobRepository.save(job);
            }
            return pending;
        });

        int processed = 0;
        for (IngestJob job : claimed) {
            try {
                if (processJob(job)) {
                    processed++;
                }
            } catch (Exception e) {
                try {
                    handleJobError(job, e);
                } catch (Exception inner) {
                    log.error("Failed to record ingest job failure: jobId={}", job.getId(), inner);
                }
            }
        }
        return processed;
    }

    private boolean processJob(IngestJob job) {
        record ParseState(JobStatus status, String errorMessage, String extractedText) {}
        ParseState parseState = tx.execute(status -> {
            Optional<ParseJob> parseJobOpt = parseJobRepository.findByFileId(job.getFileId());
            if (parseJobOpt.isEmpty()) {
                return new ParseState(null, "Parse job not found for file", null);
            }
            ParseJob pj = parseJobOpt.get();
            return new ParseState(pj.getStatus(), pj.getErrorMessage(), pj.getExtractedText());
        });

        if (parseState == null || parseState.status() == null) {
            failJob(job, parseState != null ? parseState.errorMessage() : "Parse job not found");
            return true;
        }
        if (parseState.status() == JobStatus.FAILED) {
            failJob(job, "Upstream parse job failed: "
                    + (parseState.errorMessage() != null
                    ? parseState.errorMessage() : "unknown error"));
            return true;
        }
        if (parseState.status() != JobStatus.COMPLETED) {
            int deferred = ingestJobRepository.deferIfInProgress(
                    job.getId(), job.getGeneration());
            if (deferred == 0) {
                log.debug("Ingest defer skipped — job no longer in progress: jobId={}", job.getId());
            } else {
                log.debug("Ingest deferred — parse not yet complete: fileId={}", job.getFileId());
            }
            return false;
        }

        String extractedText = parseState.extractedText();
        if (extractedText == null || extractedText.isBlank()) {
            failJob(job, "No extracted text available");
            return true;
        }

        // Chunking — CPU-only, no DB, no network
        ResolvedChunkingConfig chunkConfig = chunkingConfigResolver.resolve(job.getTenantId());
        Chunker chunker = ChunkingConfigResolver.chunkerFor(chunkConfig.strategy());
        List<TextChunk> chunks = chunker.chunk(
                extractedText, chunkConfig.chunkSize(), chunkConfig.chunkOverlap());

        if (chunks.isEmpty()) {
            failJob(job, "Chunking produced no non-empty chunks");
            return true;
        }

        EmbeddingAdapter adapter = resolveEmbeddingAdapter(job.getTenantId());
        String spaceKey = adapter == null ? null : adapter.compatibilityKey();
        int expectedDimensions = embeddingProperties.dimensions();
        List<float[]> embeddings = spaceKey != null && adapter.dimensions() == expectedDimensions
                ? encodeChunks(chunks, adapter) : List.of();
        int totalChunks = chunks.size();

        String extractionVersion = sha256(extractedText);
        int gen = job.getGeneration();
        int[] embeddedCount = {0};
        boolean[] published = {false};
        tx.executeWithoutResult(status -> {
            // Serialize publication with file deletion and reassignment.
            FileUpload liveFile = fileUploadRepository
                    .findByIdAndTenantIdForUpdate(job.getFileId(), job.getTenantId()).orElse(null);
            if (liveFile == null || liveFile.getStatus() != FileUploadStatus.READY
                    || !job.getCorpusId().equals(liveFile.getCorpusId())) {
                ingestJobRepository.failIfGeneration(
                        job.getId(), gen, "Source is no longer attached", Instant.now());
                return;
            }

            int updated = ingestJobRepository.completeIfGeneration(job.getId(), gen, Instant.now());
            if (updated == 0) {
                log.warn("Fenced write rejected for ingest job {} — generation changed", job.getId());
                return;
            }
            published[0] = true;

            vectorIndex.afterFileChunksDeleted(job.getFileId());
            documentChunkRepository.deleteAllByFileId(job.getFileId(), job.getTenantId());

            List<DocumentChunk> entities = new ArrayList<>(chunks.size());
            int previousOffset = 0;
            int sourceOffset = 0;
            for (int i = 0; i < chunks.size(); i++) {
                TextChunk chunk = chunks.get(i);
                DocumentChunk entity = new DocumentChunk(
                        job.getTenantId(), job.getFileId(), job.getCorpusId(),
                        job.getId(), chunk.index(), chunk.content(),
                        chunk.charOffset(), chunk.charLength());
                int start = chunk.charOffset();
                int end = start + chunk.content().length();
                if (start >= previousOffset && end <= extractedText.length()
                        && !splitsSurrogate(extractedText, start) && !splitsSurrogate(extractedText, end)
                        && extractedText.regionMatches(start, chunk.content(), 0, chunk.content().length())) {
                    sourceOffset += extractedText.codePointCount(previousOffset, start);
                    previousOffset = start;
                    entity.setSourceProvenance(extractionVersion, sourceOffset);
                }

                if (i < embeddings.size() && VectorSerializer.isValid(embeddings.get(i), expectedDimensions)) {
                    entity.setEmbedding(VectorSerializer.serialize(embeddings.get(i)));
                    entity.setEmbeddingSpaceKey(spaceKey);
                    embeddedCount[0]++;
                }
                entities.add(entity);
            }
            documentChunkRepository.saveAll(entities);
            vectorIndex.afterChunksStored(entities);

            // JOBS-01: Record checkpoint so recovery can skip already-persisted chunks.
            String cursor = String.valueOf(entities.size());
            ingestJobRepository.updateCheckpoint(
                    job.getId(), gen, cursor, entities.size());

            boolean allEmbedded = embeddedCount[0] == totalChunks;
            FileIngestionStatus targetStatus = allEmbedded
                    ? FileIngestionStatus.INDEXED
                    : FileIngestionStatus.PARTIALLY_INDEXED;

            FileIngestionStatus expectedCurrent = FileIngestionStatus.PROCESSING;
            fileUploadRepository.advanceIngestionStatusIfCurrent(
                    job.getFileId(), expectedCurrent, targetStatus);
        });

        if (!published[0]) {
            return false;
        }
        boolean allEmbedded = embeddedCount[0] == totalChunks;
        log.info("Ingest completed: fileId={}, corpusId={}, strategy={}, chunks={}, encoded={}, status={}",
                job.getFileId(), job.getCorpusId(), chunkConfig.strategy(),
                totalChunks, embeddedCount[0], allEmbedded ? "INDEXED" : "PARTIALLY_INDEXED");
        return true;
    }

    /**
     * Encode chunk texts via the embedding adapter. Returns null if no adapter
     * is configured; returns a list with null entries for chunks that failed
     * to encode (partial indexing). Large chunk lists are split into batches
     * sized by {@link IngestionProperties#batchSize()} to respect API limits.
     */
    private EmbeddingAdapter resolveEmbeddingAdapter(String tenantId) {
        try {
            return embeddingAdapterResolver.resolve(tenantId).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Embedding adapter unavailable during ingestion; publishing text: tenant={}", tenantId);
            return null;
        }
    }

    private List<float[]> encodeChunks(List<TextChunk> chunks, EmbeddingAdapter adapter) {
        List<String> texts = chunks.stream().map(TextChunk::content).toList();
        int batchSize = embeddingProperties.batchSize();

        List<float[]> allEmbeddings = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size() && !Thread.currentThread().isInterrupted(); start += batchSize) {
            int end = Math.min(texts.size(), start + batchSize);
            List<float[]> result = null;
            try {
                result = adapter.encodeBatch(texts.subList(start, end));
            } catch (RuntimeException e) {
                log.debug("Batch embedding failed; publishing text for {} chunks", end - start, e);
            }
            for (int offset = 0; offset < end - start; offset++) {
                allEmbeddings.add(result != null && offset < result.size() ? result.get(offset) : null);
            }
        }
        return allEmbeddings;
    }

    private void handleJobError(IngestJob job, Exception e) {
        String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        if (IngestionExceptions.isTransient(e) && job.getRetryCount() < config.maxRetries()) {
            int idx = Math.min(job.getRetryCount(), 2);
            long[] delays = {5, 15, 45};
            Instant nextRetry = Instant.now().plusSeconds(delays[idx]);
            int gen = job.getGeneration();
            tx.executeWithoutResult(s -> {
                int updated = ingestJobRepository.retryIfInProgress(job.getId(), gen, nextRetry);
                if (updated == 0) {
                    log.warn("Fenced retry rejected for ingest job {} — generation changed", job.getId());
                }
            });
            log.info("Transient ingest failure, scheduling retry {}/{}: jobId={}, error={}",
                    job.getRetryCount() + 1, config.maxRetries(),
                    job.getId(), message);
        } else {
            failJob(job, message);
        }
    }

    private void failJob(IngestJob job, String reason) {
        int gen = job.getGeneration();
        String bounded = reason != null && reason.length() > 2000 ? reason.substring(0, 2000) : reason;
        tx.executeWithoutResult(status -> {
            fileUploadRepository.findByIdAndTenantIdForUpdate(job.getFileId(), job.getTenantId());
            int updated = ingestJobRepository.failIfGeneration(
                    job.getId(), gen, bounded, Instant.now());
            if (updated == 0) {
                log.warn("Fenced fail rejected for ingest job {} — generation changed", job.getId());
                return;
            }

            fileUploadRepository.markIngestionFailedIfNotDone(job.getFileId(), job.getTenantId());
        });

        log.warn("Ingest job failed: jobId={}, fileId={}, reason={}",
                job.getId(), job.getFileId(),
                reason != null ? reason.replace('\n', ' ').replace('\r', ' ') : null);
    }
    private static boolean splitsSurrogate(String text, int boundary) {
        return boundary > 0 && boundary < text.length()
                && Character.isHighSurrogate(text.charAt(boundary - 1))
                && Character.isLowSurrogate(text.charAt(boundary));
    }

    private static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
