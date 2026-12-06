-- V83: Domain foundation for Personal Memory v2 (SR-0007)
--
-- 1. Source revision tracking: captures the edit_count of the source message
--    at extraction time, enabling revision-aware source eligibility checks.
-- 2. Operation identity: adds tool_call_id for tool-call-derived identity
--    and origin_type to distinguish identity derivation method.

ALTER TABLE user_facts ADD COLUMN source_message_revision INT;

ALTER TABLE memory_operation_ledger ADD COLUMN tool_call_id VARCHAR(255);
ALTER TABLE memory_operation_ledger ADD COLUMN origin_type VARCHAR(16) NOT NULL DEFAULT 'CONTENT';

CREATE INDEX idx_mol_toolcall ON memory_operation_ledger (tool_call_id);
