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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.corpus.Corpus;
import ai.evacortex.nyravio.corpus.CorpusRepository;
import ai.evacortex.nyravio.corpus.CorpusScope;
import ai.evacortex.nyravio.corpus.DocumentChunk;
import ai.evacortex.nyravio.corpus.DocumentChunkRepository;
import ai.evacortex.nyravio.corpus.IngestJob;
import ai.evacortex.nyravio.corpus.IngestJobRepository;
import ai.evacortex.nyravio.corpus.VectorSearchResponse;
import ai.evacortex.nyravio.corpus.VectorSearchService;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class NyravioApplicationTests {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CorpusRepository corpora;
    @Autowired private FileUploadRepository files;
    @Autowired private IngestJobRepository ingestJobs;
    @Autowired private DocumentChunkRepository chunks;
    @Autowired private VectorSearchService retrieval;

    @Test
    void embeddedSearchFindsExactTermsWithoutEmbeddingsAndRechecksFileStatus() {
        String tenant = "embedded-" + UUID.randomUUID();
        String user = UUID.randomUUID().toString();
        TenantContext.set(tenant);
        try {
            jdbc.update("INSERT INTO tenants (id, display_name) VALUES (?, 'Embedded test')", tenant);
            jdbc.update("""
                    INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                    VALUES (?, ?, ?, 'User', 'test-hash', 'USER')
                    """, user, tenant, user + "@example.test");
            Corpus corpus = corpora.save(new Corpus(tenant, user, null, "Manual", null, CorpusScope.USER_PRIVATE));
            FileUpload file = new FileUpload(UUID.randomUUID().toString(), tenant, user, "reference.txt",
                    "unused/reference.txt", 30, "text/plain");
            file.assignToCorpus(corpus.getId());
            file.advanceIngestionStatus(FileIngestionStatus.PARTIALLY_INDEXED);
            files.save(file);
            var job = new IngestJob(tenant, file.getId(), corpus.getId());
            job.markCompleted();
            ingestJobs.save(job);
            var chunk = chunks.save(new DocumentChunk(tenant, file.getId(), corpus.getId(), job.getId(), 0,
                    "ERR_FENCE_271 rejects stale jobs.", 0, 33));

            var result = retrieval.searchWithMeta(tenant, user, null, "ERR_FENCE_271", corpus.getId(), 10);
            assertThat(result.status()).isEqualTo(VectorSearchResponse.SearchStatus.OK);
            assertThat(result.results()).singleElement().satisfies(hit -> {
                assertThat(hit.chunkId()).isEqualTo(chunk.getId());
                assertThat(hit.similarity()).isNull();
                assertThat(hit.lexicalRank()).isEqualTo(1);
            });
            jdbc.update("UPDATE file_uploads SET status = 'DELETED' WHERE id = ?", file.getId());
            assertThat(retrieval.search(tenant, user, "ERR_FENCE_271", corpus.getId(), 10)).isEmpty();
        } finally {
            try {
                jdbc.update("DELETE FROM document_chunks WHERE tenant_id = ?", tenant);
                jdbc.update("DELETE FROM ingest_jobs WHERE tenant_id = ?", tenant);
                jdbc.update("DELETE FROM file_uploads WHERE tenant_id = ?", tenant);
                jdbc.update("DELETE FROM corpora WHERE tenant_id = ?", tenant);
                jdbc.update("DELETE FROM users WHERE tenant_id = ?", tenant);
                jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
            } finally {
                TenantContext.clear();
            }
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void embeddedDatabasePreservesEarlyStopAcrossRepeatedRequests(
            @Autowired ai.evacortex.nyravio.llm.ManagedConversationHistoryService history) {
        String id = UUID.randomUUID().toString();
        assertThat(history.settleTurn(id, "embedded", "user")).hasToString("STOPPED");
        assertThat(history.settleTurn(id, "embedded", "user")).hasToString("STOPPED");
        assertThat(history.settleTurn(id, "embedded", "different")).hasToString("UNCONFIRMED");
    }

    @Test
    void contextLoads() {
        // Verifies that the Spring application context starts successfully
    }
}
