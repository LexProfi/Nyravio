-- Case-insensitive unique constraint on personal tool server display_name
DROP INDEX IF EXISTS idx_personal_tool_servers_name;
CREATE UNIQUE INDEX idx_personal_tool_servers_name
    ON personal_tool_servers (tenant_id, user_id, LOWER(display_name));
