-- Case-insensitive unique constraint on personal tool server display_name.
-- Uses an application-maintained column because:
-- - Expression indexes are not supported by H2
-- - GENERATED ALWAYS AS ... STORED is PostgreSQL-only (H2 rejects STORED)
DROP INDEX IF EXISTS idx_personal_tool_servers_name;
ALTER TABLE personal_tool_servers
    ADD COLUMN display_name_lower VARCHAR(100);
CREATE UNIQUE INDEX idx_personal_tool_servers_name
    ON personal_tool_servers (tenant_id, user_id, display_name_lower);
