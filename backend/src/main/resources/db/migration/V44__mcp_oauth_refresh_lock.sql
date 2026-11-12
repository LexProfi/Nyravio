ALTER TABLE mcp_oauth_tokens
    ADD COLUMN refresh_locked_until TIMESTAMP WITH TIME ZONE;
CREATE INDEX idx_mcp_oauth_refresh_lock
    ON mcp_oauth_tokens(refresh_locked_until);