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

-- Document chunks produced by the ingest stage chunking engine.
-- Each chunk is a segment of extracted text suitable for vector encoding.
CREATE TABLE document_chunks (
    id             VARCHAR(36)  NOT NULL PRIMARY KEY,
    tenant_id      VARCHAR(128) NOT NULL REFERENCES tenants(id),
    file_id        VARCHAR(255) NOT NULL REFERENCES file_uploads(id),
    corpus_id      VARCHAR(36)  NOT NULL REFERENCES corpora(id),
    ingest_job_id  VARCHAR(36)  NOT NULL REFERENCES ingest_jobs(id),
    chunk_index    INTEGER      NOT NULL,
    text_content   TEXT         NOT NULL,
    char_offset    INTEGER      NOT NULL,
    char_length    INTEGER      NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Primary lookup: all chunks for a file, ordered by position
CREATE INDEX idx_document_chunks_file ON document_chunks(file_id, chunk_index);

-- Corpus-scoped queries for retrieval and bulk deletion
CREATE INDEX idx_document_chunks_corpus ON document_chunks(corpus_id, tenant_id);

-- Ingest job reference for re-ingestion cleanup
CREATE INDEX idx_document_chunks_ingest_job ON document_chunks(ingest_job_id);
