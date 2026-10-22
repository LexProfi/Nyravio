-- Personal tool server catalogue (per-user, per-tenant)
CREATE TABLE personal_tool_servers (
    id              VARCHAR(255)    NOT NULL,
    tenant_id       VARCHAR(128)    NOT NULL,
    user_id         VARCHAR(255)    NOT NULL,
    display_name    VARCHAR(100)    NOT NULL,
    protocol        VARCHAR(32)     NOT NULL,
    endpoint        VARCHAR(2048)   NOT NULL,
    auth_strategy   VARCHAR(32)     NOT NULL DEFAULT 'NONE',
    auth_credential TEXT,
    auth_header_name VARCHAR(255),
    enabled         BOOLEAN         NOT NULL DEFAULT TRUE,
    description     VARCHAR(500),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT fk_personal_tool_servers_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
);

CREATE INDEX idx_personal_tool_servers_owner
    ON personal_tool_servers (tenant_id, user_id);

CREATE UNIQUE INDEX idx_personal_tool_servers_name
    ON personal_tool_servers (tenant_id, user_id, display_name);
