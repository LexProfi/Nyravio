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

-- Enforce one parse job and one ingest job per file for data integrity.
DROP INDEX IF EXISTS idx_parse_jobs_file;
CREATE UNIQUE INDEX idx_parse_jobs_file ON parse_jobs(file_id);

DROP INDEX IF EXISTS idx_ingest_jobs_file;
CREATE UNIQUE INDEX idx_ingest_jobs_file ON ingest_jobs(file_id);

-- Improve index coverage for user-private and project-private corpus queries.
DROP INDEX IF EXISTS idx_corpora_owner;
CREATE INDEX idx_corpora_owner ON corpora(tenant_id, owner_id, scope, created_at DESC);

DROP INDEX IF EXISTS idx_corpora_project;
CREATE INDEX idx_corpora_project ON corpora(tenant_id, project_id, scope, created_at DESC);
