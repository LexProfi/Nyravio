-- Backfill last_modified_by for AI-extracted facts.
-- V77 set the column default to 'USER', but facts extracted by the assistant
-- (source = 'ai') should record 'ASSISTANT' as the last modifier.
-- Idempotent: only updates rows still carrying the default 'USER' value.
UPDATE user_facts SET last_modified_by = 'ASSISTANT'
    WHERE source = 'ai' AND last_modified_by = 'USER';
