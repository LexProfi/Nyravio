-- Add operation identity for at-most-once memory mutations.
-- Links tool-dispatched memory operations to the ToolExecutionLedger
-- reservation, enabling replay detection without temporal protocol.
-- NULL operation_id is permitted (user-direct facts have no operation);
-- both H2 and PostgreSQL allow multiple NULLs in a unique index.
ALTER TABLE user_facts ADD COLUMN operation_id VARCHAR(128);
CREATE UNIQUE INDEX idx_user_facts_operation_id
    ON user_facts (operation_id);
