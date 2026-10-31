ALTER TABLE chat_threads ADD COLUMN memory_extraction_enabled BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE user_facts ADD COLUMN metadata TEXT;

CREATE TABLE fact_corrections (
    id               VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(128)             NOT NULL REFERENCES tenants(id),
    user_id          VARCHAR(255)             NOT NULL REFERENCES users(id),
    original_fact_id VARCHAR(36)              NOT NULL,
    new_fact_id      VARCHAR(36),
    original_content TEXT                     NOT NULL,
    new_content      TEXT                     NOT NULL,
    corrected_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_fact_corrections_user ON fact_corrections(tenant_id, user_id);
CREATE INDEX idx_fact_corrections_original ON fact_corrections(original_fact_id);
