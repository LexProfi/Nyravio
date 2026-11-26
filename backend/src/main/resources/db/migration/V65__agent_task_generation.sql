-- V65: Add generation column for CAS fencing (AGENT-04)
ALTER TABLE agent_tasks ADD COLUMN generation INTEGER NOT NULL DEFAULT 0;
