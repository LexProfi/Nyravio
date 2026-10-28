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
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class IngestStageTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FILE_ID = "file-1";
    private static final String CORPUS_ID = "corpus-1";

    @Mock private IngestJobRepository ingestJobRepository;
    @Mock private ParseJobRepository parseJobRepository;
    @Mock private FileUploadRepository fileUploadRepository;

    private IngestStage stage;

    @BeforeEach
    void setUp() {
        IngestionProperties config = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000);
        stage = new IngestStage(ingestJobRepository, parseJobRepository,
                fileUploadRepository, config);
    }

    @Test
    void pendingJob_advancesToCompleted() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("extracted text content");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, 10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        int processed = stage.processBatch();
        assertThat(processed).isEqualTo(1);

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(ingestJobRepository, atLeastOnce()).save(captor.capture());
        IngestJob saved = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.COMPLETED)
                .findFirst().orElse(null);
        assertThat(saved).isNotNull();
    }

    @Test
    void updatesFileIngestionStatus() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("text");
        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(ingestJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, 10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(file));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<FileUpload> fileCaptor = ArgumentCaptor.forClass(FileUpload.class);
        verify(fileUploadRepository).save(fileCaptor.capture());
        assertThat(fileCaptor.getValue().getIngestionStatus())
                .isEqualTo(FileIngestionStatus.INDEXED);
    }

    @Test
    void failedUpstreamParse_inheritsFailure() {
        IngestJob job = new IngestJob(TENANT_ID, FILE_ID, CORPUS_ID);
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markFailed("extraction error");

        when(ingestJobRepository.findByStatusOrderByCreatedAtAsc(
                JobStatus.PENDING, PageRequest.of(0, 10)))
                .thenReturn(List.of(job));
        when(parseJobRepository.findByFileId(FILE_ID)).thenReturn(Optional.of(parseJob));
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(fileUploadRepository.findById(FILE_ID)).thenReturn(Optional.of(
                new FileUpload(FILE_ID, TENANT_ID, "user-1", "doc.txt",
                        "/path/doc.txt", 100L, "text/plain")));
        when(fileUploadRepository.save(any(FileUpload.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        stage.processBatch();

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(ingestJobRepository, atLeastOnce()).save(captor.capture());
        IngestJob failed = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(failed).isNotNull();
        assertThat(failed.getErrorMessage()).contains("extraction error");
    }
}
