-- Canonical mutation outcomes for at-most-once memory replay.
-- Stores the authoritative result of each tool-dispatched memory
-- operation, keyed by the ToolExecutionLedger reservation identity.
-- On replay, the original outcome is returned without re-executing
-- the mutation.
CREATE TABLE memory_operation_outcomes (
    operation_id VARCHAR(128) NOT NULL PRIMARY KEY,
    tenant_id    VARCHAR(255) NOT NULL,
    user_id      VARCHAR(255) NOT NULL,
    outcome_type VARCHAR(32)  NOT NULL,
    fact_id      VARCHAR(255),
    predecessor_id VARCHAR(255),
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
