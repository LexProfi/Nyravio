-- Artifact version storage for the artifacts canvas feature.
-- Each row represents one version of an artifact. The artifact_id column
-- is the logical artifact identity (matching the LLM-generated identifier);
-- the id column (PK) is the unique row/version identifier.

CREATE TABLE artifacts (
    id          VARCHAR(36)  NOT NULL PRIMARY KEY,
    thread_id   VARCHAR(255) NOT NULL REFERENCES chat_threads(id),
    tenant_id   VARCHAR(128) NOT NULL REFERENCES tenants(id),
    message_id  VARCHAR(255),
    artifact_id VARCHAR(255) NOT NULL,
    type        VARCHAR(64)  NOT NULL,
    title       VARCHAR(500),
    language    VARCHAR(64),
    version     INTEGER      NOT NULL DEFAULT 1,
    content     TEXT,
    created_by  VARCHAR(255) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_artifacts_thread_tenant ON artifacts(thread_id, tenant_id);
CREATE INDEX idx_artifacts_artifact_tenant ON artifacts(artifact_id, tenant_id);
CREATE UNIQUE INDEX idx_artifacts_artifact_version ON artifacts(artifact_id, tenant_id, version);
CREATE INDEX idx_artifacts_message ON artifacts(message_id);
