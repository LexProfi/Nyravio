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

import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import java.util.ArrayList;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IngestionPipelineSchedulerTest {

    @Mock private TenantRepository tenantRepository;
    @Mock private TransactionTemplate tx;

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
        org.mockito.Mockito.lenient().when(tx.execute(any()))
                .thenAnswer(invocation -> invocation.<TransactionCallback<?>>getArgument(0)
                        .doInTransaction(null));
        config = new IngestionProperties(
                5000, 10000, 12000, 15000, 10, 30, 3, 3, 2000,
                1500, 200, "sentences", 60, "auto", false, 10);
        scheduler = new IngestionPipelineScheduler(
                extractStage, bridgeStage, ingestStage,
                parseJobRepository, ingestJobRepository,
                fileUploadRepository, config,
                new TenantProperties(true, TENANT_ID, null), tenantRepository, tx);
    }

    @Test
    void schedulesEveryStageAndRecoveryInActiveTenantContextAndRestoresCaller() {
        scheduler = new IngestionPipelineScheduler(extractStage, bridgeStage, ingestStage,
                parseJobRepository, ingestJobRepository, fileUploadRepository, config,
                new TenantProperties(false, null, null), tenantRepository, tx);
        when(tenantRepository.findIdsByStatus(TenantStatus.ACTIVE)).thenReturn(List.of("a", "b"));
        List<String> stages = new ArrayList<>();
        when(extractStage.processBatch()).thenAnswer(invocation -> {
            String tenant = TenantContext.require();
            stages.add("extract:" + tenant);
            if ("a".equals(tenant)) {
                throw new IllegalStateException("unavailable tenant");
            }
            return 0;
        });
        when(bridgeStage.processBatch()).thenAnswer(invocation -> {
            stages.add("bridge:" + TenantContext.require());
            return 0;
        });
        when(ingestStage.processBatch()).thenAnswer(invocation -> {
            stages.add("ingest:" + TenantContext.require());
            return 0;
        });
        when(parseJobRepository.findStuckAfter(any(), any(), any(), any())).thenAnswer(invocation -> {
            stages.add("recovery:" + TenantContext.require());
            return List.of();
        });

        TenantContext.set("caller");
        try {
            scheduler.runExtractStage();
            scheduler.runBridgeStage();
            scheduler.runIngestStage();
            scheduler.recoverStuckJobs();
            org.assertj.core.api.Assertions.assertThat(TenantContext.get()).isEqualTo("caller");
        } finally {
            TenantContext.clear();
        }
        org.assertj.core.api.Assertions.assertThat(stages).containsExactly(
                "extract:a", "extract:b", "bridge:a", "bridge:b", "ingest:a", "ingest:b",
                "recovery:a", "recovery:a", "recovery:b", "recovery:b");
    }

    @Test
    void stuckParseJobs_resetToPending() {
        ParseJob stuckJob = new ParseJob(TENANT_ID, FILE_ID);
        stuckJob.markInProgress();

        when(parseJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(stuckJob))
                .thenReturn(List.of());
        when(ingestJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(parseJobRepository.resetIfInProgress(any(), anyInt()))
                .thenReturn(1);

        scheduler.recoverStuckJobs();

        verify(parseJobRepository).resetIfInProgress(any(), anyInt());
    }

    @Test
    void stuckJobExceedsMaxResets_markedFailed() {
        ParseJob stuckJob = new ParseJob(TENANT_ID, FILE_ID);
        stuckJob.markInProgress();
        stuckJob.resetToPending();
        stuckJob.markInProgress();
        stuckJob.resetToPending();
        stuckJob.markInProgress();
        stuckJob.resetToPending();
        stuckJob.markInProgress();

        when(parseJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of())
                .thenReturn(List.of(stuckJob))
                .thenReturn(List.of());
        when(ingestJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(parseJobRepository.failIfInProgress(any(), anyInt(), any(), any(Instant.class)))
                .thenReturn(1);

        scheduler.recoverStuckJobs();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(parseJobRepository).failIfInProgress(
                any(), anyInt(), msgCaptor.capture(), any(Instant.class));
        assertThat(msgCaptor.getValue()).contains("exceeded retry limit");
    }

    @Test
    void overdueJob_failedWithProcessingTimeMessage() {
        ParseJob overdueJob = new ParseJob(TENANT_ID, FILE_ID);
        overdueJob.markInProgress();

        when(parseJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of(overdueJob))
                .thenReturn(List.of())
                .thenReturn(List.of());
        when(ingestJobRepository.findStuckAfter(
                eq(JobStatus.IN_PROGRESS), any(Instant.class), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(parseJobRepository.failIfInProgress(any(), anyInt(), any(), any(Instant.class)))
                .thenReturn(1);

        scheduler.recoverStuckJobs();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(parseJobRepository).failIfInProgress(
                any(), anyInt(), msgCaptor.capture(), any(Instant.class));
        assertThat(msgCaptor.getValue()).contains("exceeded maximum time limit");
    }
}
