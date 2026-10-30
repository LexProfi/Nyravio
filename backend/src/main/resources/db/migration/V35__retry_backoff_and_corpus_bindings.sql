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

-- Exponential backoff: jobs won't be picked up until next_retry_at passes (spec §3.11).
ALTER TABLE parse_jobs ADD COLUMN next_retry_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE ingest_jobs ADD COLUMN next_retry_at TIMESTAMP WITH TIME ZONE;

-- Cross-scope binding: project consumes external collection without copying files (spec §3.4).
CREATE TABLE corpus_bindings (
    id          VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(128)             NOT NULL REFERENCES tenants(id),
    project_id  VARCHAR(255)             NOT NULL REFERENCES projects(id),
    corpus_id   VARCHAR(36)              NOT NULL REFERENCES corpora(id),
    created_by  VARCHAR(255)             NOT NULL REFERENCES users(id),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (project_id, corpus_id)
);

CREATE INDEX idx_corpus_bindings_project ON corpus_bindings(project_id);
CREATE INDEX idx_corpus_bindings_corpus ON corpus_bindings(corpus_id);
