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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IngestionPipelineSchedulerTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FILE_ID = "file-1";

    @Mock private ExtractStage extractStage;
    @Mock private BridgeStage bridgeStage;
    @Mock private IngestStage ingestStage;
    @Mock private ParseJobRepository parseJobRepository;
    @Mock private IngestJobRepository ingestJobRepository;
    @Mock private FileUploadRepository fileUploadRepository;

    private IngestionPipelineScheduler scheduler;
    private IngestionProperties config;

    @BeforeEach
    void setUp() {
        config = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000,
                1500, 200, "sentences", 60, "auto", false, 10);
        scheduler = new IngestionPipelineScheduler(
                extractStage, bridgeStage, ingestStage,
                parseJobRepository, ingestJobRepository,
                fileUploadRepository, config);
    }

    @Test
    void stuckParseJobs_resetToPending() {
        ParseJob stuckJob = new ParseJob(TENANT_ID, FILE_ID);
        stuckJob.markInProgress();

        // Phase 1 (overdue): empty — job is not overdue
        // Phase 2 (stuck): returns the stuck job
        when(parseJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(stuckJob));
        when(ingestJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        scheduler.recoverStuckJobs();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository).save(captor.capture());
        ParseJob saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(JobStatus.PENDING);
        assertThat(saved.getResetCount()).isEqualTo(1);
    }

    @Test
    void stuckJobExceedsMaxResets_markedFailed() {
        ParseJob stuckJob = new ParseJob(TENANT_ID, FILE_ID);
        stuckJob.markInProgress();
        stuckJob.resetToPending(); // reset 1
        stuckJob.markInProgress();
        stuckJob.resetToPending(); // reset 2
        stuckJob.markInProgress();
        stuckJob.resetToPending(); // reset 3 — at max
        stuckJob.markInProgress();

        when(parseJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(stuckJob));
        when(ingestJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        scheduler.recoverStuckJobs();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository).save(captor.capture());
        ParseJob saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(saved.getErrorMessage()).contains("exceeded retry limit");
    }

    @Test
    void overdueJob_failedWithProcessingTimeMessage() {
        ParseJob overdueJob = new ParseJob(TENANT_ID, FILE_ID);
        overdueJob.markInProgress();

        // Phase 1 (overdue): returns the overdue job
        // Phase 2 (stuck): empty — already handled
        when(parseJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of(overdueJob))
                .thenReturn(List.of());
        when(ingestJobRepository.findByStatusAndStartedAtBefore(
                eq(JobStatus.IN_PROGRESS), any(Instant.class)))
                .thenReturn(List.of());
        when(parseJobRepository.save(any(ParseJob.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        scheduler.recoverStuckJobs();

        ArgumentCaptor<ParseJob> captor = ArgumentCaptor.forClass(ParseJob.class);
        verify(parseJobRepository, atLeastOnce()).save(captor.capture());
        ParseJob saved = captor.getAllValues().stream()
                .filter(j -> j.getStatus() == JobStatus.FAILED)
                .findFirst().orElse(null);
        assertThat(saved).isNotNull();
        assertThat(saved.getErrorMessage()).contains("exceeded maximum time limit");
    }
}
