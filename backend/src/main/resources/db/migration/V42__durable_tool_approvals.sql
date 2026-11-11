CREATE TABLE tool_approval_requests (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255) NOT NULL,
    conversation_id VARCHAR(255),
    tool_name VARCHAR(500) NOT NULL,
    personal BOOLEAN NOT NULL,
    status VARCHAR(16) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    decided_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_tool_approval_state CHECK (status IN
      ('PENDING','APPROVED','REJECTED','CANCELLED','EXPIRED'))
);
CREATE INDEX idx_tool_approval_expiry ON tool_approval_requests(status,expires_at);
CREATE INDEX idx_tool_approval_conversation ON tool_approval_requests(conversation_id,status);
CREATE TABLE tool_approval_events (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    approval_id VARCHAR(36) NOT NULL REFERENCES tool_approval_requests(id),
    tenant_id VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255),
    state VARCHAR(16) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_tool_approval_events_time ON tool_approval_events(tenant_id,recorded_at);
