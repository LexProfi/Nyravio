-- Preserve implicit Replace for existing workspaces. Empty databases have no members yet.
INSERT INTO admin_config (tenant_id, config_key, config_value)
SELECT DISTINCT tenant_id, 'llm.system-prompt', '{"threadOverrideMode":"replace"}'
FROM users u WHERE NOT EXISTS (
    SELECT 1 FROM admin_config c WHERE c.tenant_id = u.tenant_id AND c.config_key = 'llm.system-prompt'
);

ALTER TABLE registered_models ADD COLUMN prompt_profile VARCHAR(48);
