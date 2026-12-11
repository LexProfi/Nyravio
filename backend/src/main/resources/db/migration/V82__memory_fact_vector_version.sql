-- Tracks the fact version at indexing time so retrieval can exclude stale vectors.
ALTER TABLE memory_fact_vectors ADD COLUMN fact_version INTEGER NOT NULL DEFAULT 0;
