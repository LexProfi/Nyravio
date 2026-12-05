-- V81: Temporal validity and tombstone lifecycle for memory operation ledger.
-- Adds expires_at for operation identity temporal bound,
-- and tombstone flag for tombstone lifecycle management.
ALTER TABLE memory_operation_ledger ADD COLUMN expires_at TIMESTAMP;
ALTER TABLE memory_operation_ledger ADD COLUMN tombstone BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_mol_tenant_expires
    ON memory_operation_ledger (tenant_id, expires_at);
