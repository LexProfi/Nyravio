CREATE TABLE prompts (
    id                  VARCHAR(36) NOT NULL PRIMARY KEY,
    tenant_id           VARCHAR(128) NOT NULL REFERENCES tenants(id),
    owner_id            VARCHAR(255) NOT NULL REFERENCES users(id),
    title               VARCHAR(120) NOT NULL,
    description         TEXT,
    system_component    TEXT,
    user_component      TEXT,
    category            VARCHAR(60),
    visibility          VARCHAR(20) NOT NULL DEFAULT 'PRIVATE',
    project_id          VARCHAR(255) REFERENCES projects(id),
    featured            BOOLEAN NOT NULL DEFAULT FALSE,
    featured_position   INTEGER,
    variables           TEXT NOT NULL DEFAULT '[]',
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_prompts_tenant_owner ON prompts(tenant_id, owner_id);
CREATE INDEX idx_prompts_tenant_visibility ON prompts(tenant_id, visibility);
CREATE INDEX idx_prompts_project ON prompts(project_id);
CREATE INDEX idx_prompts_tenant_featured ON prompts(tenant_id, featured);
