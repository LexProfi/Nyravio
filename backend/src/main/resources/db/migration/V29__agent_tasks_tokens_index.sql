-- V29: Agent task token tracking columns + composite state index
-- IT-092: Agent Orchestration Hardening

ALTER TABLE agent_tasks ADD COLUMN total_input_tokens BIGINT NOT NULL DEFAULT 0;
ALTER TABLE agent_tasks ADD COLUMN total_output_tokens BIGINT NOT NULL DEFAULT 0;

CREATE INDEX idx_agent_tasks_tenant_owner_state
    ON agent_tasks (tenant_id, owner_id, state);
