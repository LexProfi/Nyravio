-- Tool trust preferences: per-user per-tool approval bypass.
CREATE TABLE tool_trust_preferences (
    id VARCHAR(36) PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255) NOT NULL REFERENCES users(id),
    qualified_tool_name VARCHAR(500) NOT NULL,
    trust_level VARCHAR(20) NOT NULL DEFAULT 'ASK',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX idx_ttp_unique
    ON tool_trust_preferences (tenant_id, user_id, qualified_tool_name);
