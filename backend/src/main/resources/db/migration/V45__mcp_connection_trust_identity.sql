ALTER TABLE tool_trust_preferences ADD COLUMN connection_fingerprint VARCHAR(64);
ALTER TABLE tool_approval_requests ADD COLUMN connection_fingerprint VARCHAR(64);
