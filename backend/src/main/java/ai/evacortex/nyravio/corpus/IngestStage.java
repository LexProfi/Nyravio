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
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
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
 * splits the extracted text into chunks using the configured strategy, encodes
 * each chunk into a dense embedding vector (when the embedding adapter is
 * configured), persists the chunks, and advances the file status to INDEXED.
 *
 * <p>Empty/whitespace-only chunks are discarded before persistence.
 * Per-chunk encoding failure is tolerated — failed chunks are stored
 * without an embedding vector (partial indexing, spec §3.15).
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

    IngestStage(IngestJobRepository ingestJobRepository,
                ParseJobRepository parseJobRepository,
                FileUploadRepository fileUploadRepository,
                DocumentChunkRepository documentChunkRepository,
                ChunkingConfigResolver chunkingConfigResolver,
                EmbeddingAdapterResolver embeddingAdapterResolver,
                VectorIndex vectorIndex,
                IngestionProperties config,
                EmbeddingProperties embeddingProperties) {
        this.ingestJobRepository = ingestJobRepository;
        this.parseJobRepository = parseJobRepository;
        this.fileUploadRepository = fileUploadRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.chunkingConfigResolver = chunkingConfigResolver;
        this.embeddingAdapterResolver = embeddingAdapterResolver;
        this.vectorIndex = vectorIndex;
        this.config = config;
        this.embeddingProperties = embeddingProperties;
    }

    @Transactional
    int processBatch() {
        List<IngestJob> pending = ingestJobRepository.findRetryablePending(
                JobStatus.PENDING, Instant.now(), PageRequest.of(0, config.batchSize()));

        int processed = 0;
        for (IngestJob job : pending) {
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
            job.deferToPending();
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
        vectorIndex.afterFileChunksDeleted(job.getFileId());
        documentChunkRepository.deleteAllByFileId(job.getFileId(), job.getTenantId());

        // Encode chunks via embedding adapter (if configured)
        List<float[]> embeddings = encodeChunks(chunks, job.getTenantId());

        // Persist chunks in batch for performance
        List<DocumentChunk> entities = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            TextChunk chunk = chunks.get(i);
            DocumentChunk entity = new DocumentChunk(
                    job.getTenantId(),
                    job.getFileId(),
                    job.getCorpusId(),
                    job.getId(),
                    chunk.index(),
                    chunk.content(),
                    chunk.charOffset(),
                    chunk.charLength());

            if (embeddings != null && i < embeddings.size() && embeddings.get(i) != null) {
                float[] vec = embeddings.get(i);
                if (vec.length != embeddingProperties.dimensions()) {
                    log.warn("Embedding dimension mismatch: expected={}, actual={}, "
                            + "chunkIndex={}. Skipping embedding for this chunk.",
                            embeddingProperties.dimensions(), vec.length, i);
                } else {
                    entity.setEmbedding(VectorSerializer.serialize(vec));
                }
            }

            entities.add(entity);
        }
        documentChunkRepository.saveAll(entities);

        // Update the vector index with newly stored chunks
        vectorIndex.afterChunksStored(entities);

        // Mark job completed and advance file status
        job.markCompleted();
        ingestJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.advanceIngestionStatus(FileIngestionStatus.INDEXED);
            fileUploadRepository.save(file);
        });

        int encoded = embeddings != null
                ? (int) embeddings.stream().filter(Objects::nonNull).count() : 0;
        log.info("Ingest completed: fileId={}, corpusId={}, strategy={}, chunks={}, encoded={}",
                job.getFileId(), job.getCorpusId(), chunkConfig.strategy(),
                chunks.size(), encoded);
        return true;
    }

    /**
     * Encode chunk texts via the embedding adapter. Returns null if no adapter
     * is configured; returns a list with null entries for chunks that failed
     * to encode (partial indexing). Large chunk lists are split into batches
     * sized by {@link IngestionProperties#batchSize()} to respect API limits.
     */
    private List<float[]> encodeChunks(List<TextChunk> chunks, String tenantId) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingAdapterResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return null;
        }

        EmbeddingAdapter adapter = adapterOpt.get();
        List<String> texts = chunks.stream().map(TextChunk::content).toList();
        int batchSize = embeddingProperties.batchSize();

        if (texts.size() <= batchSize) {
            return encodeSingleBatch(adapter, texts);
        }

        // Split into batches and merge results
        List<float[]> allEmbeddings = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batchSize) {
            int end = Math.min(start + batchSize, texts.size());
            List<String> batch = texts.subList(start, end);
            List<float[]> batchResult = encodeSingleBatch(adapter, batch);
            if (batchResult != null) {
                allEmbeddings.addAll(batchResult);
            } else {
                // Fill with nulls for this failed batch (partial indexing)
                for (int i = 0; i < batch.size(); i++) {
                    allEmbeddings.add(null);
                }
            }
        }
        return allEmbeddings;
    }

    private List<float[]> encodeSingleBatch(EmbeddingAdapter adapter, List<String> texts) {
        try {
            return adapter.encodeBatch(texts);
        } catch (Exception e) {
            log.warn("Batch embedding failed for {} chunks, storing without vectors: {}",
                    texts.size(), e.getMessage());
            return null;
        }
    }

    private void handleJobError(IngestJob job, Exception e) {
        String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        if (IngestionExceptions.isTransient(e) && job.getRetryCount() < config.maxRetries()) {
            job.incrementRetryCount();
            ingestJobRepository.save(job);
            log.info("Transient ingest failure, scheduling retry {}/{} (next at {}): jobId={}, error={}",
                    job.getRetryCount(), config.maxRetries(), job.getNextRetryAt(),
                    job.getId(), message);
        } else {
            failJob(job, message);
        }
    }

    private void failJob(IngestJob job, String reason) {
        job.markFailed(reason);
        ingestJobRepository.save(job);

        fileUploadRepository.findById(job.getFileId()).ifPresent(file -> {
            file.markIngestionFailed();
            fileUploadRepository.save(file);
        });

        log.warn("Ingest job failed: jobId={}, fileId={}, reason={}",
                job.getId(), job.getFileId(),
                reason != null ? reason.replace('\n', ' ').replace('\r', ' ') : null);
    }
}
