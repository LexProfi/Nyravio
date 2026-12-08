-- V86: Canonical outcome storage, payload binding and schema widening
--      for operation identity coverage across all mutation entry points.
--
-- Changes:
--   1. Widen command_type (16→32) for longer operation names.
--   2. Widen outcome (32→64) for structured outcome labels.
--   3. Add canonical_outcome (TEXT) for replay-sufficient outcome data.
--   4. Add payload_hash (VARCHAR 64) for payload binding verification.
--   5. Make source_message_id and content_hash nullable — management
--      API operations derive identity from server-issued tokens, not
--      from source messages or content.

ALTER TABLE memory_operation_ledger ALTER COLUMN command_type TYPE VARCHAR(32);
ALTER TABLE memory_operation_ledger ALTER COLUMN outcome TYPE VARCHAR(64);

ALTER TABLE memory_operation_ledger ADD COLUMN canonical_outcome TEXT;
ALTER TABLE memory_operation_ledger ADD COLUMN payload_hash VARCHAR(64);

ALTER TABLE memory_operation_ledger ALTER COLUMN source_message_id DROP NOT NULL;
ALTER TABLE memory_operation_ledger ALTER COLUMN content_hash DROP NOT NULL;
