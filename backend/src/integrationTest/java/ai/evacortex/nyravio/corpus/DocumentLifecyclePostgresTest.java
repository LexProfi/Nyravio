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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadService;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;

@TestPropertySource(properties = {
        "nyravio.ingestion.extract-initial-delay-ms=3600000",
        "nyravio.ingestion.bridge-initial-delay-ms=3600000",
        "nyravio.ingestion.ingest-initial-delay-ms=3600000"
})
class DocumentLifecyclePostgresTest extends PostgresIntegrationTestBase {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CorpusRepository corpora;
    @Autowired private CorpusBindingRepository bindings;
    @Autowired private ProjectRepository projects;
    @Autowired private FileUploadRepository files;
    @Autowired private ParseJobRepository parseJobs;
    @Autowired private IngestJobRepository ingestJobs;
    @Autowired private DocumentChunkRepository chunks;
    @Autowired private VectorIndex pgvector;
    @Autowired private VectorSearchService search;
    @Autowired private CorpusService corpusService;
    @Autowired private FileUploadService uploads;
    @Autowired private IngestStage ingest;
    @Autowired private ProjectAccessPolicy projectAccess;
    @Autowired private CorpusAccessPolicy corpusAccess;
    @Autowired private EmbeddingProperties embeddingProperties;
    @Autowired private KnowledgeRetrievalProperties retrievalProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private EmbeddingAdapterResolver embeddings;

    private String tenant;
    private String user;
    private float[] vector;
    private EmbeddingAdapter adapter;

    @BeforeEach
    void setup() {
        tenant = "retrieval-" + UUID.randomUUID();
        TenantContext.set(tenant);
        user = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tenants (id, display_name) VALUES (?, ?)", tenant, "Retrieval");
        jdbc.update("""
                INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                VALUES (?, ?, ?, 'User', 'test-hash', 'USER')
                """, user, tenant, user + "@example.test");
        vector = new float[embeddingProperties.dimensions()];
        vector[0] = 1;
        adapter = mock(EmbeddingAdapter.class);
        when(embeddings.resolve(tenant)).thenReturn(Optional.of(adapter));
        when(adapter.dimensions()).thenReturn(vector.length);
        when(adapter.encode("query")).thenReturn(vector);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bothDeletionPathsRemoveDocumentsAndSuppressOldIndexCandidates(boolean viaCollection) {
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        EmbeddedVectorIndex embedded = new EmbeddedVectorIndex(chunks, vector.length);
        embedded.initializeEmpty();
        try {
            // Keep this independent index copy stale deliberately.
            embedded.afterChunksStored(List.of(chunk));
            var embeddedSearch = new VectorSearchService(Runnable::run, embeddings, embedded,
                    corpora, bindings, projectAccess, corpusAccess, chunks, retrievalProperties, transactionManager);
            assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).hasSize(1);
            assertThat(embeddedSearch.search(tenant, user, "query", corpus.getId(), 10)).hasSize(1);

            if (viaCollection) {
                corpusService.deleteFileFromCorpus(tenant, user, Role.USER, corpus.getId(), chunk.getFileId());
            } else {
                uploads.softDelete(chunk.getFileId(), tenant, user);
            }

            var file = files.findById(chunk.getFileId()).orElseThrow();
            assertThat(file.getStatus()).isEqualTo(FileUploadStatus.DELETED);
            assertThat(file.getCorpusId()).isNull();
            assertThat(parseJobs.findByFileId(file.getId())).isEmpty();
            assertThat(ingestJobs.findByFileId(file.getId())).isEmpty();
            assertThat(chunks.findById(chunk.getId())).isEmpty();
            assertThat(embedded.findSimilar(tenant, List.of(corpus.getId()), vector, 10)).hasSize(1);
            assertThat(embeddedSearch.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
            assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
        } finally {
            embedded.shutdown();
        }
    }

    @Test
    void stalePgvectorRowsCannotReturnDetachedDisabledOrRevokedSources() {
        Project project = projects.save(new Project(tenant, user, "Project", null));
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        var binding = bindings.save(new CorpusBinding(tenant, project.getId(), corpus.getId(), user));
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).hasSize(1);

        corpus.setEnabled(false);
        corpora.save(corpus);
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).isEmpty();
        corpus.setEnabled(true);
        corpora.save(corpus);

        bindings.delete(binding);
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).isEmpty();
        jdbc.update("UPDATE file_uploads SET corpus_id = NULL WHERE id = ?", chunk.getFileId());
        assertThat(pgvector.findSimilar(tenant, List.of(corpus.getId()), vector, 10)).hasSize(1);
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void managementAndBoundSearchRecheckTheSourceProjectGrant() {
        Project source = projects.save(new Project(tenant, user, "Source", null));
        Project target = projects.save(new Project(tenant, user, "Target", null));
        Corpus corpus = corpora.save(new Corpus(tenant, null, source.getId(),
                "Project documents", null, CorpusScope.PROJECT_PRIVATE));
        indexedDocument(corpus);
        bindings.save(new CorpusBinding(tenant, target.getId(), corpus.getId(), user));

        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
        assertThat(search.searchManagedCorpus(tenant, user, Role.USER, corpus, "query", 10)).hasSize(1);
        assertThat(search.search(tenant, user, target.getId(), "query", corpus.getId(), 10)).hasSize(1);

        String owner = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                VALUES (?, ?, ?, 'New owner', 'test-hash', 'USER')
                """, owner, tenant, owner + "@example.test");
        jdbc.update("UPDATE projects SET owner_id = ? WHERE id = ?", owner, source.getId());

        assertThat(search.searchManagedCorpus(tenant, user, Role.USER, corpus, "query", 10)).isEmpty();
        assertThat(search.search(tenant, user, target.getId(), "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void ingestionPersistsSearchablePgvectorEmbeddings() {
        Corpus corpus = privateCorpus();
        FileUpload file = file(corpus, FileIngestionStatus.PROCESSING);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("A document with a persisted embedding.");
        parseJobs.save(parse);
        ingestJobs.save(new IngestJob(tenant, file.getId(), corpus.getId()));
        when(adapter.encodeBatch(anyList())).thenReturn(List.of(vector));

        assertThat(ingest.processBatch()).isEqualTo(1);

        assertThat(files.findById(file.getId()).orElseThrow().getIngestionStatus())
                .isEqualTo(FileIngestionStatus.INDEXED);
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10))
                .singleElement().extracting(VectorSearchResult::fileId).isEqualTo(file.getId());
    }

    @Test
    void lateEmbeddingCompletionCannotRestoreDeletedSource() {
        Corpus corpus = privateCorpus();
        FileUpload file = file(corpus, FileIngestionStatus.PROCESSING);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("The source was deleted during embedding.");
        parseJobs.save(parse);
        ingestJobs.save(new IngestJob(tenant, file.getId(), corpus.getId()));
        when(adapter.encodeBatch(anyList())).thenAnswer(invocation -> {
            uploads.softDelete(file.getId(), tenant, user);
            return List.of(vector);
        });

        assertThat(ingest.processBatch()).isZero();

        assertThat(files.findById(file.getId()).orElseThrow().getStatus())
                .isEqualTo(FileUploadStatus.DELETED);
        assertThat(ingestJobs.findByFileId(file.getId())).isEmpty();
        assertThat(chunks.countByFileId(file.getId())).isZero();
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
    }

    private Corpus privateCorpus() {
        return corpora.save(new Corpus(tenant, user, null, "Documents", null, CorpusScope.USER_PRIVATE));
    }

    private FileUpload file(Corpus corpus, FileIngestionStatus status) {
        FileUpload file = new FileUpload(UUID.randomUUID().toString(), tenant, user,
                "example.txt", "unused/example.txt", 12, "text/plain");
        file.assignToCorpus(corpus.getId());
        file.advanceIngestionStatus(status);
        return files.save(file);
    }

    private DocumentChunk indexedDocument(Corpus corpus) {
        FileUpload file = file(corpus, FileIngestionStatus.INDEXED);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("Example text");
        parseJobs.save(parse);
        IngestJob indexed = new IngestJob(tenant, file.getId(), corpus.getId());
        indexed.markCompleted();
        ingestJobs.save(indexed);
        var chunk = new DocumentChunk(tenant, file.getId(), corpus.getId(), indexed.getId(),
                0, "Example text", 0, 12);
        chunk.setEmbedding(VectorSerializer.serialize(vector));
        return chunks.save(chunk);
    }
}
