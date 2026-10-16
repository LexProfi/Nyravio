CREATE TABLE projects (
    id              VARCHAR(255) NOT NULL PRIMARY KEY,
    tenant_id       VARCHAR(128) NOT NULL REFERENCES tenants(id),
    owner_id        VARCHAR(255) NOT NULL REFERENCES users(id),
    name            VARCHAR(255) NOT NULL,
    description     TEXT,
    archived        BOOLEAN NOT NULL DEFAULT FALSE,
    settings        TEXT,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_projects_tenant ON projects(tenant_id);
CREATE INDEX idx_projects_owner ON projects(tenant_id, owner_id, archived);

CREATE TABLE project_members (
    id              VARCHAR(255) NOT NULL PRIMARY KEY,
    project_id      VARCHAR(255) NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    user_id         VARCHAR(255) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_label      VARCHAR(100) DEFAULT 'member',
    joined_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (project_id, user_id)
);

CREATE INDEX idx_project_members_user ON project_members(user_id);
CREATE INDEX idx_project_members_project ON project_members(project_id);
