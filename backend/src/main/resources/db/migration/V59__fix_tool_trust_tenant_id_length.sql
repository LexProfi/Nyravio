-- Fix tool_trust_preferences.tenant_id length to match the standard VARCHAR(128).
-- V22 incorrectly created it as VARCHAR(36).
ALTER TABLE tool_trust_preferences ALTER COLUMN tenant_id SET DATA TYPE VARCHAR(128);
