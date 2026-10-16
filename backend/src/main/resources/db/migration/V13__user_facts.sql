CREATE TABLE user_facts (
    id              VARCHAR(255) NOT NULL,
    tenant_id       VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id         VARCHAR(255) NOT NULL REFERENCES users(id),
    content         TEXT NOT NULL,
    category        VARCHAR(64)  NOT NULL DEFAULT 'uncategorized',
    conversation_id VARCHAR(255),
    project_id      VARCHAR(255),
    confidence      DOUBLE PRECISION,
    forgotten       BOOLEAN NOT NULL DEFAULT FALSE,
    forgotten_at    TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX idx_user_facts_tenant_user_active
    ON user_facts (tenant_id, user_id, forgotten, created_at DESC);

CREATE INDEX idx_user_facts_tenant
    ON user_facts (tenant_id);
