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
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.embedding.VectorSerializer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

@ExtendWith(MockitoExtension.class)
class EmbeddedVectorIndexTest {

    private static final String TENANT_ID = "tenant-1";
    private static final int DIMENSIONS = 4;

    @Mock private DocumentChunkRepository documentChunkRepository;

    private EmbeddedVectorIndex index;

    @BeforeEach
    void setUp() {
        index = new EmbeddedVectorIndex(documentChunkRepository, DIMENSIONS);
    }

    @Test
    void initialize_loadsChunksFromDatabase() {
        DocumentChunk chunk = createChunk("c1", "corpus-1", "file-1",
                0, "hello world", new float[]{0.1f, 0.2f, 0.3f, 0.4f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(chunk)));

        index.initialize();

        assertThat(index.isInitialized()).isTrue();
        assertThat(index.size()).isEqualTo(1);
    }

    @Test
    void initialize_skipsChunksWithoutEmbedding() {
        DocumentChunk withEmb = createChunk("c1", "corpus-1", "file-1",
                0, "has embedding", new float[]{0.1f, 0.2f, 0.3f, 0.4f});
        DocumentChunk withoutEmb = createChunk("c2", "corpus-1", "file-1",
                1, "no embedding", null);

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(withEmb, withoutEmb)));

        index.initialize();

        assertThat(index.size()).isEqualTo(1);
    }

    @Test
    void initialize_skipsChunksWithWrongDimensions() {
        DocumentChunk wrongDim = createChunk("c1", "corpus-1", "file-1",
                0, "wrong dims", new float[]{0.1f, 0.2f}); // 2 dims instead of 4

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(wrongDim)));

        index.initialize();

        assertThat(index.size()).isEqualTo(0);
    }

    @Test
    void findSimilar_returnsEmptyBeforeInitialization() {
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.1f, 0.2f, 0.3f, 0.4f}, "test-space", 10);

        assertThat(results).isEmpty();
    }

    @Test
    void findSimilar_returnsMatchingChunks() {
        // Add chunks via initialize
        DocumentChunk c1 = createChunk("c1", "corpus-1", "file-1",
                0, "relevant content", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk c2 = createChunk("c2", "corpus-1", "file-1",
                1, "other content", new float[]{0.0f, 0.0f, 0.9f, 0.1f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(c1, c2)));

        index.initialize();

        // Query close to c1's vector
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.85f, 0.15f, 0.0f, 0.0f}, "test-space", 10);

        assertThat(results).isNotEmpty();
        // The result closest to query should be c1
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
        assertThat(results.get(0).textContent()).isEqualTo("relevant content");
        assertThat(results.get(0).similarity()).isGreaterThan(0.0);
    }

    @Test
    void findSimilar_filtersbyCorpusId() {
        DocumentChunk inScope = createChunk("c1", "corpus-1", "file-1",
                0, "in scope", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk outOfScope = createChunk("c2", "corpus-2", "file-2",
                0, "out of scope", new float[]{0.85f, 0.15f, 0.0f, 0.0f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(inScope, outOfScope)));

        index.initialize();

        // Search only in corpus-1
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.9f, 0.1f, 0.0f, 0.0f}, "test-space", 10);

        assertThat(results).allMatch(r -> r.corpusId().equals("corpus-1"));
    }

    @Test
    void findSimilar_respectsMaxResults() {
        List<DocumentChunk> chunks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            float[] vec = new float[]{0.5f + i * 0.01f, 0.3f, 0.1f, 0.1f};
            chunks.add(createChunk("c" + i, "corpus-1", "file-1",
                    i, "chunk " + i, vec));
        }

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(chunks));

        index.initialize();

        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.5f, 0.3f, 0.1f, 0.1f}, "test-space", 2);

        assertThat(results).hasSizeLessThanOrEqualTo(2);
    }

    @Test
    void afterChunksStored_addsNewVectorsToIndex() {
        // Initialize empty
        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        index.initialize();
        assertThat(index.size()).isEqualTo(0);

        // Add chunks after init
        DocumentChunk chunk = createChunk("c1", "corpus-1", "file-1",
                0, "new content", new float[]{0.5f, 0.3f, 0.1f, 0.1f});
        index.afterChunksStored(List.of(chunk));

        assertThat(index.size()).isEqualTo(1);

        // Verify searchable
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.5f, 0.3f, 0.1f, 0.1f}, "test-space", 10);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
    }

    @Test
    void afterChunksStored_skipsChunksWithoutEmbedding() {
        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        index.initialize();

        DocumentChunk noEmb = createChunkNoEmbedding("c1", "corpus-1", "file-1",
                0, "no embedding");
        index.afterChunksStored(List.of(noEmb));

        assertThat(index.size()).isEqualTo(0);
    }

    @Test
    void afterChunksStored_isIdempotent() {
        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        index.initialize();

        DocumentChunk chunk = createChunk("c1", "corpus-1", "file-1",
                0, "content", new float[]{0.5f, 0.3f, 0.1f, 0.1f});

        // Add twice
        index.afterChunksStored(List.of(chunk));
        index.afterChunksStored(List.of(chunk));

        assertThat(index.size()).isEqualTo(1);
    }

    @Test
    void afterChunksStored_noOpBeforeInitialization() {
        DocumentChunk chunk = createChunk("c1", "corpus-1", "file-1",
                0, "content", new float[]{0.5f, 0.3f, 0.1f, 0.1f});
        index.afterChunksStored(List.of(chunk));

        // Should not throw or add anything
        assertThat(index.size()).isEqualTo(0);
    }

    @Test
    void afterCorpusChunksDeleted_removesFromIndex() {
        DocumentChunk c1 = createChunk("c1", "corpus-1", "file-1",
                0, "keep", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk c2 = createChunk("c2", "corpus-2", "file-2",
                0, "remove", new float[]{0.0f, 0.9f, 0.1f, 0.0f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(c1, c2)));
        index.initialize();
        assertThat(index.size()).isEqualTo(2);

        index.afterCorpusChunksDeleted("corpus-2");

        assertThat(index.size()).isEqualTo(1);

        // Verify only corpus-1 chunks are searchable
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1", "corpus-2"),
                new float[]{0.0f, 0.9f, 0.1f, 0.0f}, "test-space", 10);
        assertThat(results).allMatch(r -> r.corpusId().equals("corpus-1"));
    }

    @Test
    void afterFileChunksDeleted_removesFromIndex() {
        DocumentChunk c1 = createChunk("c1", "corpus-1", "file-1",
                0, "keep", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk c2 = createChunk("c2", "corpus-1", "file-2",
                0, "remove", new float[]{0.0f, 0.9f, 0.1f, 0.0f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(c1, c2)));
        index.initialize();
        assertThat(index.size()).isEqualTo(2);

        index.afterFileChunksDeleted("file-2");

        assertThat(index.size()).isEqualTo(1);
    }

    @Test
    void afterCorpusChunksDeleted_noOpBeforeInitialization() {
        index.afterCorpusChunksDeleted("corpus-1");
        // Should not throw
    }

    @Test
    void deletedCount_tracksDeletedNodes() {
        DocumentChunk c1 = createChunk("c1", "corpus-1", "file-1",
                0, "first", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk c2 = createChunk("c2", "corpus-2", "file-2",
                0, "second", new float[]{0.0f, 0.9f, 0.1f, 0.0f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(c1, c2)));
        index.initialize();
        assertThat(index.deletedCount()).isEqualTo(0);

        index.afterCorpusChunksDeleted("corpus-2");

        assertThat(index.deletedCount()).isEqualTo(1);
        assertThat(index.size()).isEqualTo(1);
    }

    @Test
    void compact_rebuildsGraphAndResetsCounters() {
        DocumentChunk c1 = createChunk("c1", "corpus-1", "file-1",
                0, "surviving", new float[]{0.9f, 0.1f, 0.0f, 0.0f});
        DocumentChunk c2 = createChunk("c2", "corpus-2", "file-2",
                0, "deleted", new float[]{0.0f, 0.9f, 0.1f, 0.0f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(c1, c2)));
        index.initialize();

        index.afterCorpusChunksDeleted("corpus-2");
        assertThat(index.deletedCount()).isEqualTo(1);

        index.compact();

        assertThat(index.size()).isEqualTo(1);
        assertThat(index.deletedCount()).isEqualTo(0);

        // Verify surviving chunk is still searchable after compaction
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.9f, 0.1f, 0.0f, 0.0f}, "test-space", 10);
        assertThat(results).hasSize(1);
        assertThat(results.get(0).chunkId()).isEqualTo("c1");
    }

    @Test
    void shutdown_releasesResources() {
        DocumentChunk chunk = createChunk("c1", "corpus-1", "file-1",
                0, "content", new float[]{0.5f, 0.3f, 0.1f, 0.1f});

        when(documentChunkRepository.findAll(any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(chunk)));
        index.initialize();
        assertThat(index.isInitialized()).isTrue();

        index.shutdown();

        assertThat(index.isInitialized()).isFalse();
        assertThat(index.size()).isEqualTo(0);
        // findSimilar returns empty after shutdown
        List<VectorSearchResult> results = index.findSimilar(
                TENANT_ID, List.of("corpus-1"),
                new float[]{0.5f, 0.3f, 0.1f, 0.1f}, "test-space", 10);
        assertThat(results).isEmpty();
    }

    @Test
    void compact_noOpBeforeInitialization() {
        index.compact();
        // Should not throw
    }

    private DocumentChunk createChunk(String id, String corpusId, String fileId,
                                      int chunkIndex, String text, float[] embedding) {
        DocumentChunk chunk = new DocumentChunk(
                TENANT_ID, fileId, corpusId, "ingest-job-1",
                chunkIndex, text, 0, text.length());
        // Set the ID via reflection to use our test ID
        try {
            var idField = DocumentChunk.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(chunk, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        if (embedding != null) {
            chunk.setEmbedding(VectorSerializer.serialize(embedding));
            chunk.setEmbeddingSpaceKey("test-space");
        }
        return chunk;
    }

    private DocumentChunk createChunkNoEmbedding(String id, String corpusId,
                                                  String fileId, int chunkIndex,
                                                  String text) {
        return createChunk(id, corpusId, fileId, chunkIndex, text, null);
    }
}
