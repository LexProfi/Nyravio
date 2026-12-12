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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PgvectorVectorIndexTest {

    private static final String TENANT_ID = "test-tenant";

    @Mock private DocumentChunkRepository documentChunkRepository;

    private PgvectorVectorIndex index;

    @BeforeEach
    void setUp() {
        index = new PgvectorVectorIndex(documentChunkRepository);
    }

    @Test
    void findSimilar_delegatesToRepository() {
        float[] queryVec = {0.1f, 0.2f, 0.3f};
        List<String> corpusIds = List.of("c1");

        Object[] row = createRow("chunk-1", "file-1", "c1", 0, "text", 0.85);
        when(documentChunkRepository.findSimilarChunks(
                eq(TENANT_ID), eq(corpusIds), any(String.class), eq("test-space"), eq(10)))
                .thenReturn(List.<Object[]>of(row));

        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, corpusIds, queryVec, "test-space", 10);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("chunk-1");
        assertThat(results.get(0).fileId()).isEqualTo("file-1");
        assertThat(results.get(0).corpusId()).isEqualTo("c1");
        assertThat(results.get(0).textContent()).isNull();
        assertThat(results.get(0).similarity()).isEqualTo(0.85);
    }

    @Test
    void findSimilar_serializesQueryVector() {
        float[] queryVec = {0.5f, -0.3f};
        when(documentChunkRepository.findSimilarChunks(
                any(), anyList(), eq("[0.5,-0.3]"), eq("test-space"), anyInt()))
                .thenReturn(List.of());

        index.findSimilar(TENANT_ID, List.of("c1"), queryVec, "test-space", 5);

        verify(documentChunkRepository).findSimilarChunks(
                eq(TENANT_ID), eq(List.of("c1")), eq("[0.5,-0.3]"), eq("test-space"), eq(5));
    }

    @Test
    void findSimilar_returnsEmpty_whenNoResults() {
        when(documentChunkRepository.findSimilarChunks(
                any(), anyList(), any(), eq("test-space"), anyInt()))
                .thenReturn(List.of());

        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("c1"), new float[]{0.1f}, "test-space", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void afterChunksStored_isNoOp() {
        index.afterChunksStored(List.of());
        verifyNoInteractions(documentChunkRepository);
    }

    @Test
    void afterCorpusChunksDeleted_isNoOp() {
        index.afterCorpusChunksDeleted("c1");
        verifyNoInteractions(documentChunkRepository);
    }

    @Test
    void afterFileChunksDeleted_isNoOp() {
        index.afterFileChunksDeleted("f1");
        verifyNoInteractions(documentChunkRepository);
    }

    private Object[] createRow(String id, String fileId, String corpusId,
                               int chunkIndex, String textContent,
                               double similarity) {
        return new Object[]{id, fileId, corpusId, chunkIndex, BigDecimal.valueOf(similarity)};
    }
}
