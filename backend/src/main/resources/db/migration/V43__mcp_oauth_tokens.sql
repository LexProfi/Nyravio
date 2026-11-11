-- OAuth 2.1 PKCE state and audience-bound encrypted MCP tokens.
CREATE TABLE mcp_oauth_states (
    state_hash VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255) NOT NULL,
    connection_id VARCHAR(36) NOT NULL,
    resource VARCHAR(2048) NOT NULL,
    issuer VARCHAR(2048) NOT NULL,
    token_endpoint VARCHAR(2048) NOT NULL,
    redirect_uri VARCHAR(2048) NOT NULL,
    verifier_enc TEXT NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_mcp_oauth_states_expiry ON mcp_oauth_states(expires_at);
CREATE TABLE mcp_oauth_tokens (
    tenant_id VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255) NOT NULL,
    connection_id VARCHAR(36) NOT NULL,
    resource VARCHAR(2048) NOT NULL,
    issuer VARCHAR(2048) NOT NULL,
    token_endpoint VARCHAR(2048) NOT NULL,
    access_enc TEXT NOT NULL,
    refresh_enc TEXT,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (tenant_id,user_id,connection_id)
);
CREATE INDEX idx_mcp_oauth_tokens_expiry ON mcp_oauth_tokens(expires_at);
