-- Separate identity validity from replay retention in the operation ledger.
--
-- identity_expires_at: absolute timestamp when the identity itself expires
--   (issuedAt + identityValidityPeriodSeconds, set once at recording).
-- Distinct from expires_at which tracks the replay retention window end
--   (executionTime + replayRetentionWindowSeconds).
--
-- Legacy entries (pre-V87) have NULL identity_expires_at. The application
-- falls back to expires_at for expiry checks on legacy entries.

ALTER TABLE memory_operation_ledger
    ADD COLUMN identity_expires_at TIMESTAMP WITH TIME ZONE;
