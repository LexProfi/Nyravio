-- V82: Memory fact vectors table for semantic retrieval.
-- Stores embeddings for fact content to enable similarity-based retrieval.
-- BYTEA works in both PostgreSQL and H2.
CREATE TABLE memory_fact_vectors (
    fact_id VARCHAR(255) NOT NULL,
    tenant_id VARCHAR(128) NOT NULL,
    embedding BYTEA NOT NULL,
    model_id VARCHAR(128) NOT NULL,
    dimensions INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (fact_id),
    CONSTRAINT fk_mfv_fact FOREIGN KEY (fact_id) REFERENCES user_facts(id)
);

CREATE INDEX idx_mfv_tenant ON memory_fact_vectors (tenant_id);
