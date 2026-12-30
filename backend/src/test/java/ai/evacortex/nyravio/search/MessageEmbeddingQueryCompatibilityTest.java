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
package ai.evacortex.nyravio.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.Query;

/**
 * DEF-009: Verifies that the pgvector cosine-distance query in
 * {@link MessageRepository} casts {@code m.embedding} to {@code vector}
 * before applying the {@code <=>} operator. This cast makes the query
 * work whether the column type is TEXT (pre-V62 migration) or the
 * native {@code vector} type (post-V62 migration), because PostgreSQL
 * can cast a TEXT-formatted bracket literal to vector when pgvector is
 * installed.
 *
 * <p>Also verifies that {@link VectorSerializer} produces the
 * bracket-delimited text format ({@code [f1,f2,...,fn]}) that
 * PostgreSQL accepts for the {@code ::vector} cast, and that
 * {@link HybridSearchService} forwards that serialised string as the
 * query parameter.
 */
@ExtendWith(MockitoExtension.class)
class MessageEmbeddingQueryCompatibilityTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String USER_ID   = "user-1";

    @Mock private KeywordSearchStrategy keywordStrategy;
    @Mock private VectorSearchService vectorSearchService;
    @Mock private EmbeddingAdapterResolver embeddingAdapterResolver;
    @Mock private MessageRepository messageRepository;
    @Mock private SnippetGenerator snippetGenerator;
    @Mock private ThreadRepository threadRepository;
    @Mock private EmbeddingAdapter embeddingAdapter;

    private HybridSearchService service;

    @BeforeEach
    void setUp() {
        HybridSearchProperties props = new HybridSearchProperties(
                30, 50, 200, 5, true, 500, 2, 20, 200, 60, 0.0, 2);
        // pgvectorNativeQueryEnabled = true: forces the semantic path to execute
        service = new HybridSearchService(
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor(),
                keywordStrategy, vectorSearchService,
                embeddingAdapterResolver, messageRepository,
                props, snippetGenerator, threadRepository, true);
    }

    // -----------------------------------------------------------------------
    // 1. Query string contains the m.embedding::vector cast (DEF-009 fix)
    // -----------------------------------------------------------------------

    /**
     * Inspects the {@code @Query} annotation on
     * {@link MessageRepository#findSimilarMessageThreads} via reflection
     * and asserts that both occurrences of the cosine operator use
     * {@code m.embedding::vector} rather than the bare {@code m.embedding}.
     *
     * <p>This ensures the fix is not accidentally reverted: if the cast is
     * removed the annotation value no longer contains the expected substring
     * and the test fails immediately without needing a live database.
     */
    @Test
    void findSimilarMessageThreads_queryContainsVectorCastOnEmbeddingColumn()
            throws NoSuchMethodException {
        Method method = MessageRepository.class.getMethod(
                "findSimilarMessageThreads",
                String.class, String.class, String.class, String.class, int.class);
        Query queryAnnotation = method.getAnnotation(Query.class);
        assertThat(queryAnnotation).isNotNull();

        String sql = queryAnnotation.value();

        // Both SELECT-list similarity expression and ORDER BY must use the cast.
        assertThat(sql)
                .as("SELECT similarity expression must cast embedding to vector")
                .contains("m.embedding::vector <=>");
        assertThat(sql)
                .as("ORDER BY clause must cast embedding to vector")
                .contains("ORDER BY ct.id, m.embedding::vector <=>");

        // Confirm no bare m.embedding <=> without the ::vector cast remains.
        String stripped = sql.replace("m.embedding::vector", "");
        assertThat(stripped)
                .as("No bare m.embedding <=> without ::vector cast should remain")
                .doesNotContain("m.embedding <=>");
    }

    // -----------------------------------------------------------------------
    // 2. VectorSerializer produces pgvector-compatible text format
    // -----------------------------------------------------------------------

    @Test
    void toPgvectorLiteral_producesBracketDelimitedFormat() {
        float[] vector = {0.1f, 0.2f, 0.3f};
        String literal = VectorSerializer.toPgvectorLiteral(vector);

        assertThat(literal).startsWith("[");
        assertThat(literal).endsWith("]");
        assertThat(literal).isEqualTo("[0.1,0.2,0.3]");
    }

    @Test
    void toPgvectorLiteral_negativeAndZeroComponents() {
        float[] vector = {-1.0f, 0.0f, 0.5f};
        String literal = VectorSerializer.toPgvectorLiteral(vector);
        assertThat(literal).isEqualTo("[-1.0,0.0,0.5]");
    }

    @Test
    void toPgvectorLiteral_singleDimension() {
        String literal = VectorSerializer.toPgvectorLiteral(new float[]{0.42f});
        assertThat(literal).isEqualTo("[0.42]");
    }

    @Test
    void toPgvectorLiteral_avoidsSciNotation() {
        // Very small positive value that Float.toString() might render in scientific notation.
        float[] vector = {0.00001f};
        String literal = VectorSerializer.toPgvectorLiteral(vector);
        assertThat(literal)
                .as("pgvector literal must not contain scientific notation")
                .doesNotContainPattern("[Ee][+-]?\\d");
        assertThat(literal).startsWith("[");
        assertThat(literal).endsWith("]");
    }

    // -----------------------------------------------------------------------
    // 3. HybridSearchService passes the serialised vector as TEXT string
    //    to findSimilarMessageThreads when pgvector is available
    // -----------------------------------------------------------------------

    @Test
    void searchConversations_passesTextFormattedVectorToRepository() {
        float[] queryVector = {0.1f, 0.2f, 0.3f};
        String expectedLiteral = "[0.1,0.2,0.3]";

        when(keywordStrategy.searchConversations(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());
        when(vectorSearchService.isAvailable(TENANT_ID)).thenReturn(true);
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode(any())).thenReturn(queryVector);
        when(messageRepository.findSimilarMessageThreads(
                anyString(), anyString(), anyString(), isNull(), anyInt()))
                .thenReturn(List.of());

        service.searchConversations(TENANT_ID, USER_ID, "test query", null, 10);

        ArgumentCaptor<String> vectorCaptor = ArgumentCaptor.forClass(String.class);
        verify(messageRepository).findSimilarMessageThreads(
                eq(TENANT_ID), eq(USER_ID), vectorCaptor.capture(), isNull(), anyInt());

        assertThat(vectorCaptor.getValue())
                .as("Query vector must be passed as pgvector bracket-literal text")
                .isEqualTo(expectedLiteral);
    }

    @Test
    void searchConversations_semanticResultAboveThresholdIncluded() {
        float[] queryVector = {0.1f, 0.2f, 0.3f};
        Instant now = Instant.now();

        when(keywordStrategy.searchConversations(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());
        when(vectorSearchService.isAvailable(TENANT_ID)).thenReturn(true);
        when(embeddingAdapterResolver.resolve(TENANT_ID))
                .thenReturn(Optional.of(embeddingAdapter));
        when(embeddingAdapter.encode(any())).thenReturn(queryVector);

        // Simulate a row returned from the native query with high similarity.
        // Use Collections.singletonList to avoid Object[] type inference issues
        // with List.of() under Java generics.
        Object[] row = new Object[]{"t1", "Thread A", null,
                java.sql.Timestamp.from(now), 0.8, "m-t1", "t1"};
        List<Object[]> rows = java.util.Collections.singletonList(row);
        when(messageRepository.findSimilarMessageThreads(
                anyString(), anyString(), anyString(), isNull(), anyInt()))
                .thenReturn(rows);
        when(snippetGenerator.generate(eq("t1"), any(), anyInt()))
                .thenReturn("snippet");

        List<ConversationSearchResult> results =
                service.searchConversations(TENANT_ID, USER_ID, "test query", null, 10);

        assertThat(results).isNotEmpty();
        assertThat(results.getFirst().threadId()).isEqualTo("t1");
        assertThat(results.getFirst().messageId()).isEqualTo("m-t1");
    }
}
