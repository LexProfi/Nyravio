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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.corpus.ChunkingConfigResolver.ResolvedChunkingConfig;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class IngestStageTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FILE_ID = "file-1";
    private static final String CORPUS_ID = "corpus-1";

    @Mock private IngestJobRepository ingestJobRepository;
    @Mock private ParseJobRepository parseJobRepository;
    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private DocumentChunkRepository documentChunkRepository;
    @Mock private ChunkingConfigResolver chunkingConfigResolver;
    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private VectorIndex vectorIndex;
    @Mock private TransactionTemplate tx;

    private IngestStage stage;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(tx.execute(any())).thenAnswer(inv -> {
            org.springframework.transaction.support.TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });
        org.mockito.Mockito.lenient().doAnswer(inv -> {
            ((java.util.function.Consumer<org.springframework.transaction.TransactionStatus>)
                    inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());

        IngestionProperties config = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000,
                1500, 200, "sentences", 60, "auto", false, 10);
        EmbeddingProperties embeddingProps = new EmbeddingProperties(
                3, "text-embedding-3-small", 60, 2, 100, 300);
        stage = new IngestStage(ingestJobRepository, parseJobRepository,
                fileUploadRepository, documentChunkRepository,
                chunkingConfigResolver, embeddingAdapterResolver, vectorIndex,
                config, embeddingProps, tx);
    }

    @Test
    void pendingJob_chunksTextAndAdvancesToCompleted() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("First sentence. Second sentence. Third sentence.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        int processed = stage.processBatch();
        assertThat(processed).isEqualTo(1);

        // Verify vector index lifecycle: delete old, then store new
        verify(vectorIndex).afterFileChunksDeleted(FILE_ID);
        verify(vectorIndex).afterChunksStored(any());

        verify(ingestJobRepository).completeIfGeneration(
                any(), anyInt(), any(Instant.class));
    }

    @Test
    void persistsDocumentChunks() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("First sentence. Second sentence. Third sentence.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        stage.processBatch();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());

        List<DocumentChunk> savedChunks = chunkCaptor.getValue();
        assertThat(savedChunks).isNotEmpty();
        assertThat(savedChunks.get(0).getTenantId()).isEqualTo(TENANT_ID);
        assertThat(savedChunks.get(0).getFileId()).isEqualTo(FILE_ID);
        assertThat(savedChunks.get(0).getCorpusId()).isEqualTo(CORPUS_ID);
        assertThat(savedChunks.get(0).getChunkIndex()).isZero();
        assertThat(savedChunks.get(0).getTextContent()).isNotBlank();
    }

    @Test
    void updatesFileIngestionStatus() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("Some text content.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        stage.processBatch();

        ArgumentCaptor<FileUpload> fileCaptor = ArgumentCaptor.forClass(FileUpload.class);
        verify(fileUploadRepository).save(fileCaptor.capture());
        // No embedding adapter configured → chunks stored without vectors → PARTIALLY_INDEXED
        assertThat(fileCaptor.getValue().getIngestionStatus())
                .isEqualTo(FileIngestionStatus.PARTIALLY_INDEXED);
    }

    @Test
    void failedUpstreamParse_inheritsFailure() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markFailed("extraction error");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.failIfGeneration(any(), anyInt(), any(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(
                new FileUpload(FILE_ID, TENANT_ID, "user-1", "doc.txt",
                        "/path/doc.txt", 100L, "text/plain")));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(ingestJobRepository).failIfGeneration(
                any(), anyInt(), msgCaptor.capture(), any(Instant.class));
        assertThat(msgCaptor.getValue()).contains("extraction error");
    }

    @Test
    void blankExtractedText_failsJob() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("   ");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.failIfGeneration(any(), anyInt(), any(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(
                new FileUpload(FILE_ID, TENANT_ID, "user-1", "doc.txt",
                        "/path/doc.txt", 100L, "text/plain")));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(ingestJobRepository).failIfGeneration(
                any(), anyInt(), msgCaptor.capture(), any(Instant.class));
        assertThat(msgCaptor.getValue()).contains("No extracted text");
    }

    @Test
    void deletesExistingChunksBeforeReChunking() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("Some document text.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        stage.processBatch();

        verify(vectorIndex).afterFileChunksDeleted(FILE_ID);
        verify(documentChunkRepository).deleteAllByFileId(FILE_ID, TENANT_ID);
    }

    @Test
    void usesFixedWindowStrategy_whenConfigured() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        String text = "word ".repeat(200); // ~1000 chars
        parseJob.markCompleted(text);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.FIXED_WINDOW, 200, 50));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        stage.processBatch();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());
        // Fixed window with 200 target, 50 overlap, ~1000 chars → multiple chunks
        assertThat(chunkCaptor.getValue()).hasSizeGreaterThan(1);
    }

    @Test
    void missingParseJob_failsIngestJob() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.empty());
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.failIfGeneration(any(), anyInt(), any(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(
                new FileUpload(FILE_ID, TENANT_ID, "user-1", "doc.txt",
                        "/path/doc.txt", 100L, "text/plain")));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(ingestJobRepository).failIfGeneration(
                any(), anyInt(), msgCaptor.capture(), any(Instant.class));
        assertThat(msgCaptor.getValue()).contains("Parse job not found");
    }

    @Test
    void parseStillInProgress_defersToNextTick() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markInProgress(); // not yet completed

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(ingestJobRepository, atLeastOnce()).save(captor.capture());
        // Should have been reverted to PENDING, not FAILED
        IngestJob last = captor.getAllValues().get(captor.getAllValues().size() - 1);
        assertThat(last.getStatus()).isEqualTo(JobStatus.PENDING);
        // No chunks should have been created
        verify(documentChunkRepository, never()).saveAll(any());
    }

    @Test
    void parsePending_defersToNextTick() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        // Parse job stays PENDING

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(ingestJobRepository, atLeastOnce()).save(captor.capture());
        IngestJob last = captor.getAllValues().get(captor.getAllValues().size() - 1);
        assertThat(last.getStatus()).isEqualTo(JobStatus.PENDING);
    }

    // --- Embedding adapter tests ---

    @Test
    void encodesChunks_whenEmbeddingAdapterConfigured() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("Some text content.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        EmbeddingAdapter mockAdapter = org.mockito.Mockito.mock(EmbeddingAdapter.class);
        float[] mockVector = new float[]{0.1f, 0.2f, 0.3f};
        when(mockAdapter.encodeBatch(any())).thenReturn(List.of(mockVector));

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(mockAdapter));

        stage.processBatch();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());

        List<DocumentChunk> savedChunks = chunkCaptor.getValue();
        assertThat(savedChunks).isNotEmpty();
        assertThat(savedChunks.get(0).getEmbedding()).isNotNull();
        assertThat(savedChunks.get(0).getEmbedding()).contains("0.1");
    }

    @Test
    void chunksStoredWithoutEmbedding_whenAdapterNotConfigured() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("Some text content.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.empty());

        stage.processBatch();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());

        List<DocumentChunk> savedChunks = chunkCaptor.getValue();
        assertThat(savedChunks).isNotEmpty();
        assertThat(savedChunks.get(0).getEmbedding()).isNull();
    }

    @Test
    void partialNullEmbeddings_onlyEncodedChunksGetVectors() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        // Use FIXED_WINDOW with small chunk size to guarantee multiple chunks
        String longText = "word ".repeat(100); // ~500 chars
        parseJob.markCompleted(longText);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        EmbeddingAdapter mockAdapter = org.mockito.Mockito.mock(EmbeddingAdapter.class);
        float[] vec = {0.1f, 0.2f, 0.3f};
        when(mockAdapter.encodeBatch(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            List<String> texts = inv.getArgument(0);
            java.util.List<float[]> result = new java.util.ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                // Null out the second chunk to simulate partial failure
                result.add(i == 1 ? null : vec);
            }
            return result;
        });

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.FIXED_WINDOW, 100, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(mockAdapter));

        stage.processBatch();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());

        List<DocumentChunk> savedChunks = chunkCaptor.getValue();
        assertThat(savedChunks).hasSizeGreaterThanOrEqualTo(3);
        // First chunk should have embedding
        assertThat(savedChunks.get(0).getEmbedding()).isNotNull();
        // Second chunk (index 1) should be null — partial failure
        assertThat(savedChunks.get(1).getEmbedding()).isNull();
        // Third chunk should have embedding
        assertThat(savedChunks.get(2).getEmbedding()).isNotNull();
    }

    @Test
    void completesSuccessfully_whenBatchEncodingFails() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("Some text content.");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        EmbeddingAdapter mockAdapter = org.mockito.Mockito.mock(EmbeddingAdapter.class);
        when(mockAdapter.encodeBatch(any()))
                .thenThrow(new RuntimeException("Embedding service unavailable"));

        when(ingestJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(ingestJobRepository.completeIfGeneration(any(), anyInt(), any(Instant.class)))
                .thenReturn(1);
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(documentChunkRepository.saveAll(any()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(chunkingConfigResolver.resolve(TENANT_ID))
                .thenReturn(new ResolvedChunkingConfig(
                        ChunkingStrategy.SENTENCES, 1500, 0));
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(mockAdapter));

        int processed = stage.processBatch();

        // Job should still complete despite encoding failure (partial indexing)
        assertThat(processed).isEqualTo(1);
        verify(ingestJobRepository).completeIfGeneration(
                any(), anyInt(), any(Instant.class));

        // Chunks should be saved without embeddings
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DocumentChunk>> chunkCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(documentChunkRepository).saveAll(chunkCaptor.capture());
        assertThat(chunkCaptor.getValue()).isNotEmpty();
        assertThat(chunkCaptor.getValue().get(0).getEmbedding()).isNull();
    }

    @Test
    void isTransient_recognizesNetworkErrors() {
        assertThat(IngestionExceptions.isTransient(new java.io.IOException("connection reset"))).isTrue();
        assertThat(IngestionExceptions.isTransient(
                new RuntimeException(new java.util.concurrent.TimeoutException("timed out"))))
                .isTrue();
        assertThat(IngestionExceptions.isTransient(
                new java.io.UncheckedIOException(new java.io.IOException("timeout"))))
                .isTrue();
        assertThat(IngestionExceptions.isTransient(new IllegalStateException("bad state"))).isFalse();
    }
}
