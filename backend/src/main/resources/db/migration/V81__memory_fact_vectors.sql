-- Embedding vectors for semantic similarity retrieval of memory facts.
-- One vector per fact; reindexed when the embedding model changes.

CREATE TABLE memory_fact_vectors (
    fact_id     VARCHAR(255) NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(128) NOT NULL,
    embedding   BYTEA        NOT NULL,
    model_id    VARCHAR(128) NOT NULL,
    dimensions  INTEGER      NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_memory_fact_vectors_tenant ON memory_fact_vectors (tenant_id);
