-- Command-level deduplication includes repeated tool requests assigned a new
-- provider tool_call_id inside the SAME server-owned execution.
-- A later conversation turn gets a fresh execution_id and remains eligible.
CREATE UNIQUE INDEX ux_tool_execution_command_fingerprint
    ON tool_execution_ledger(tenant_id, actor_id, execution_id, tool_name, payload_hash);