-- Add missing foreign key constraint on agent_task_steps.tenant_id.
-- The parent table (agent_tasks) already references tenants(id); this
-- ensures step records cannot reference a non-existent tenant.

ALTER TABLE agent_task_steps
    ADD CONSTRAINT fk_agent_task_steps_tenant
    FOREIGN KEY (tenant_id) REFERENCES tenants(id);
