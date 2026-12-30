-- Existing bindings remain private until the current owner opts in.
ALTER TABLE corpus_bindings ADD COLUMN granted_by VARCHAR(255);
ALTER TABLE projects ADD COLUMN deletion_requested BOOLEAN NOT NULL DEFAULT FALSE;
