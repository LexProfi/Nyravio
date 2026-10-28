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

-- Document corpora: named, scoped collections of uploaded files.
CREATE TABLE corpora (
    id          VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(128)             NOT NULL REFERENCES tenants(id),
    owner_id    VARCHAR(255)             REFERENCES users(id),
    project_id  VARCHAR(255)             REFERENCES projects(id),
    name        VARCHAR(120)             NOT NULL,
    description TEXT,
    scope       VARCHAR(20)              NOT NULL DEFAULT 'USER_PRIVATE',
    enabled     BOOLEAN                  NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_corpora_tenant ON corpora(tenant_id, scope, enabled);
CREATE INDEX idx_corpora_owner ON corpora(tenant_id, owner_id);
CREATE INDEX idx_corpora_project ON corpora(project_id);

-- Extend file_uploads with corpus binding and ingestion tracking.
ALTER TABLE file_uploads ADD COLUMN corpus_id VARCHAR(36) REFERENCES corpora(id);
ALTER TABLE file_uploads ADD COLUMN ingestion_status VARCHAR(20) NOT NULL DEFAULT 'UPLOADED';

CREATE INDEX idx_file_uploads_corpus ON file_uploads(corpus_id, ingestion_status);

-- Parse jobs: track text extraction from uploaded files.
CREATE TABLE parse_jobs (
    id             VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id      VARCHAR(128)             NOT NULL REFERENCES tenants(id),
    file_id        VARCHAR(255)             NOT NULL REFERENCES file_uploads(id),
    status         VARCHAR(20)              NOT NULL DEFAULT 'PENDING',
    extracted_text TEXT,
    error_message  VARCHAR(2000),
    retry_count    INTEGER                  NOT NULL DEFAULT 0,
    reset_count    INTEGER                  NOT NULL DEFAULT 0,
    started_at     TIMESTAMP WITH TIME ZONE,
    completed_at   TIMESTAMP WITH TIME ZONE,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_parse_jobs_status ON parse_jobs(status, created_at);
CREATE INDEX idx_parse_jobs_file ON parse_jobs(file_id);

-- Ingest jobs: track ingestion of parsed text into a corpus.
CREATE TABLE ingest_jobs (
    id             VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id      VARCHAR(128)             NOT NULL REFERENCES tenants(id),
    file_id        VARCHAR(255)             NOT NULL REFERENCES file_uploads(id),
    corpus_id      VARCHAR(36)              NOT NULL REFERENCES corpora(id),
    status         VARCHAR(20)              NOT NULL DEFAULT 'PENDING',
    error_message  VARCHAR(2000),
    retry_count    INTEGER                  NOT NULL DEFAULT 0,
    reset_count    INTEGER                  NOT NULL DEFAULT 0,
    started_at     TIMESTAMP WITH TIME ZONE,
    completed_at   TIMESTAMP WITH TIME ZONE,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_ingest_jobs_status ON ingest_jobs(status, created_at);
CREATE INDEX idx_ingest_jobs_file ON ingest_jobs(file_id);
CREATE INDEX idx_ingest_jobs_corpus ON ingest_jobs(corpus_id);
