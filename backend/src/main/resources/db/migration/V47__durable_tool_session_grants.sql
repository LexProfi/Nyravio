-- Version-scoped personal SESSION trust shared by every application replica.
-- The owner and endpoint fingerprint are part of the immutable grant identity.
CREATE TABLE tool_trust_session_grants (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL REFERENCES tenants(id),
    user_id VARCHAR(255) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    tool_name VARCHAR(500) NOT NULL,
    connection_fingerprint VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_tool_trust_session_expiry
    ON tool_trust_session_grants(expires_at);
CREATE INDEX idx_tool_trust_session_owner
    ON tool_trust_session_grants(tenant_id, user_id, tool_name);
