-- V60: Add persisted active-branch head pointer to chat_threads.
-- Replaces the full-table scan of truncated=false messages when resolving
-- the conversation head for the optimistic concurrency check.

ALTER TABLE chat_threads ADD COLUMN active_head_message_id VARCHAR(255);

-- Backfill: derive the current head from the existing truncated flags.
-- Uses a correlated subquery compatible with both PostgreSQL and H2.
UPDATE chat_threads t
SET active_head_message_id = (
    SELECT m.id FROM chat_messages m
    WHERE m.thread_id = t.id AND m.truncated = false
    ORDER BY m.created_at DESC, m.id DESC
    LIMIT 1
);
