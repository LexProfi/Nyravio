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
import static org.mockito.Mockito.never;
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
class BridgeStageTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FILE_ID = "file-1";
    private static final String CORPUS_ID = "corpus-1";

    @Mock private ParseJobRepository parseJobRepository;
    @Mock private IngestJobRepository ingestJobRepository;
    @Mock private FileUploadRepository fileUploadRepository;

    private BridgeStage stage;

    @BeforeEach
    void setUp() {
        IngestionProperties config = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000,
                1500, 200, "sentences", 60, "auto", false, 10);
        stage = new BridgeStage(parseJobRepository, ingestJobRepository,
                fileUploadRepository, config);
    }

    @Test
    void completedParseWithCorpus_createsIngestJob() {
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("extracted text");

        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");
        file.assignToCorpus(CORPUS_ID);

        when(parseJobRepository.findUnbridgedByStatus(
                JobStatus.COMPLETED, PageRequest.of(0, 10)))
                .thenReturn(List.of(parseJob));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate(FILE_ID, TENANT_ID))
                .thenReturn(Optional.of(file));
        when(parseJobRepository.existsByIdAndStatusAndGeneration(
                parseJob.getId(), JobStatus.COMPLETED, parseJob.getGeneration())).thenReturn(true);
        when(ingestJobRepository.save(any(IngestJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        int created = stage.processBatch();
        assertThat(created).isEqualTo(1);

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(ingestJobRepository).save(captor.capture());
        IngestJob saved = captor.getValue();
        assertThat(saved.getFileId()).isEqualTo(FILE_ID);
        assertThat(saved.getCorpusId()).isEqualTo(CORPUS_ID);
        assertThat(saved.getStatus()).isEqualTo(JobStatus.PENDING);
    }

    @Test
    void completedParseWithoutCorpus_noIngestJob() {
        ParseJob parseJob = new ParseJob(TENANT_ID, FILE_ID);
        parseJob.markCompleted("extracted text");

        FileUpload file = new FileUpload(FILE_ID, TENANT_ID, "user-1",
                "doc.txt", "/path/doc.txt", 100L, "text/plain");

        when(parseJobRepository.findUnbridgedByStatus(
                JobStatus.COMPLETED, PageRequest.of(0, 10)))
                .thenReturn(List.of(parseJob));
        when(fileUploadRepository.findByIdAndTenantIdForUpdate(FILE_ID, TENANT_ID))
                .thenReturn(Optional.of(file));

        int created = stage.processBatch();
        assertThat(created).isEqualTo(0);

        verify(ingestJobRepository, never()).save(any(IngestJob.class));
    }
}
