-- JOBS-01: Recovery checkpoint columns for ingest and parse jobs.
-- checkpoint_cursor tracks the last successfully processed position
-- so that recovery can resume from where processing left off.
-- chunks_processed counts the number of chunks committed so far.

ALTER TABLE ingest_jobs ADD COLUMN checkpoint_cursor VARCHAR(255);
ALTER TABLE ingest_jobs ADD COLUMN chunks_processed INTEGER NOT NULL DEFAULT 0;

ALTER TABLE parse_jobs ADD COLUMN checkpoint_cursor VARCHAR(255);
ALTER TABLE parse_jobs ADD COLUMN chunks_processed INTEGER NOT NULL DEFAULT 0;
