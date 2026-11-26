-- MCP-02: Credential versioning for personal tool servers.
-- Monotonically incremented on every credential update so that
-- cross-instance MCP clients can detect stale connections.
ALTER TABLE personal_tool_servers
    ADD COLUMN credential_version INTEGER NOT NULL DEFAULT 1;
