-- V67: Execution ownership and lease columns for agent tasks (AGENT-03)
ALTER TABLE agent_tasks ADD COLUMN owner_instance_id VARCHAR(255);
ALTER TABLE agent_tasks ADD COLUMN lease_expires_at TIMESTAMP WITH TIME ZONE;
