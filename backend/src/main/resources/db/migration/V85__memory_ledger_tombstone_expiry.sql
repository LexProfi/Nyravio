-- Separate tombstone retention deadline from identity validity deadline.
-- Previously expiresAt was reused: overwritten when transitioning to tombstone,
-- losing the original identity validity timestamp.
ALTER TABLE memory_operation_ledger ADD COLUMN tombstone_expires_at TIMESTAMP WITH TIME ZONE;

-- Backfill: existing tombstones use their current expiresAt as tombstone deadline.
UPDATE memory_operation_ledger SET tombstone_expires_at = expires_at WHERE tombstone = true;
