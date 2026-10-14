CREATE TABLE groups (
    id          VARCHAR(255) NOT NULL,
    tenant_id   VARCHAR(128) NOT NULL,
    name        VARCHAR(255) NOT NULL,
    description TEXT,
    created_by  VARCHAR(255) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (created_by) REFERENCES users(id),
    UNIQUE (tenant_id, name)
);

CREATE INDEX idx_groups_tenant_id ON groups(tenant_id);

CREATE TABLE group_members (
    id          VARCHAR(255) NOT NULL,
    group_id    VARCHAR(255) NOT NULL,
    user_id     VARCHAR(255) NOT NULL,
    role_label  VARCHAR(100),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (group_id) REFERENCES groups(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    UNIQUE (group_id, user_id)
);

CREATE INDEX idx_group_members_user ON group_members(user_id);
CREATE INDEX idx_group_members_group ON group_members(group_id);

CREATE TABLE permission_grants (
    id            VARCHAR(255) NOT NULL,
    tenant_id     VARCHAR(128) NOT NULL,
    grantee_type  VARCHAR(16) NOT NULL,
    grantee_id    VARCHAR(255) NOT NULL,
    permission    VARCHAR(64) NOT NULL,
    grant_type    VARCHAR(16) NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    UNIQUE (tenant_id, grantee_type, grantee_id, permission)
);

CREATE INDEX idx_permission_grants_grantee ON permission_grants(tenant_id, grantee_type, grantee_id);
