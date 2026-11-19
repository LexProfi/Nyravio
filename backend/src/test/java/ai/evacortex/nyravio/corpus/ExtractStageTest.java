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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.nio.charset.StandardCharsets;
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
class ExtractStageTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FILE_ID = "file-1";

    @Mock private ParseJobRepository parseJobRepository;
    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private FileStorageService fileStorageService;
    @Mock private DocumentExtractorClient extractorClient;
    @Mock private TransactionTemplate tx;

    private ExtractStage stage;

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
        stage = new ExtractStage(parseJobRepository, fileUploadRepository,
                fileStorageService, extractorClient, config, tx);
    }

    @Test
    void textFile_extractsUtf8Content() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "notes.txt", "/path/notes.txt", 100L, "text/plain");
        byte[] content = "Hello world — UTF-8 content".getBytes(StandardCharsets.UTF_8);

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/notes.txt")).thenReturn(Optional.of(content));
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        int processed = stage.processBatch();
        assertThat(processed).isEqualTo(1);

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob saved = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.COMPLETED)
                .findFirst().orElse(null);
        assertThat(saved).isNotNull();
        assertThat(saved.getExtractedText()).isEqualTo("Hello world — UTF-8 content");
    }

    @Test
    void markdownFile_extractsContent() {
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "readme.md", "/path/readme.md", 50L, "application/octet-stream");
        assertThat(ExtractStage.isTextFile(file)).isTrue();
    }

    @Test
    void binaryFile_noExtractor_failsWithClearMessage() throws Exception {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "report.pdf", "/path/report.pdf", 5000L, "application/pdf");
        byte[] content = new byte[]{0x25, 0x50, 0x44, 0x46}; // %PDF

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/report.pdf")).thenReturn(Optional.of(content));
        doReturn(Optional.empty())
                .when(extractorClient).extract(any(byte[].class), any(), any());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob failed = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(failed).isNotNull();
        assertThat(failed.getErrorMessage()).contains("extractor not configured");
    }

    @Test
    void missingFileOnDisk_failsWithMessage() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "notes.txt", "/path/notes.txt", 100L, "text/plain");

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/notes.txt")).thenReturn(Optional.empty());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob failed = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(failed).isNotNull();
        assertThat(failed.getErrorMessage()).contains("File not found on disk");
    }

    @Test
    void emptyExtraction_failsWithMessage() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "empty.txt", "/path/empty.txt", 0L, "text/plain");

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/empty.txt"))
                .thenReturn(Optional.of("   \n  ".getBytes(StandardCharsets.UTF_8)));
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob failed = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(failed).isNotNull();
        assertThat(failed.getErrorMessage()).contains("empty");
    }

    @Test
    void errorMessageBoundedAt2000Chars() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        String longError = "x".repeat(3000);
        job.markFailed(longError);
        assertThat(job.getErrorMessage()).hasSize(2000);
    }

    @Test
    void transientIoException_retriesInsteadOfFailing() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "notes.txt", "/path/notes.txt", 100L, "text/plain");

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/notes.txt"))
                .thenThrow(new java.io.UncheckedIOException(
                        new java.io.IOException("disk I/O error")));
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob retried = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.PENDING && j.getRetryCount() > 0)
                .findFirst().orElse(null);
        assertThat(retried).isNotNull();
        assertThat(retried.getRetryCount()).isEqualTo(1);
    }

    @Test
    void transientFailure_exhaustsRetriesThenFails() {
        ParseJob job = new ParseJob(TENANT_ID, FILE_ID);
        // Simulate already retried 3 times (maxRetries = 3)
        job.incrementRetryCount();
        job.incrementRetryCount();
        job.incrementRetryCount();
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "notes.txt", "/path/notes.txt", 100L, "text/plain");

        when(parseJobRepository.findRetryablePending(
                eq(JobStatus.PENDING), any(Instant.class), eq(10)))
                .thenReturn(List.of(job));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(fileStorageService.read("/path/notes.txt"))
                .thenThrow(new java.io.UncheckedIOException(
                        new java.io.IOException("persistent disk error")));
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob failed = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(failed).isNotNull();
    }

    @Test
    void isTransient_recognizesIoExceptions() {
        assertThat(IngestionExceptions.isTransient(new java.io.IOException("read error"))).isTrue();
        assertThat(IngestionExceptions.isTransient(
                new RuntimeException(new java.util.concurrent.TimeoutException()))).isTrue();
        assertThat(IngestionExceptions.isTransient(new IllegalArgumentException("bad arg"))).isFalse();
    }
}
