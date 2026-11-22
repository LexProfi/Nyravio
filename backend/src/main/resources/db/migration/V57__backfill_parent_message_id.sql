-- Backfill parent_message_id for historical messages that were created
-- before the application started populating this column. Within each
-- thread, messages are linked in chronological order (created_at, id)
-- so that the conversation tree reflects the original linear sequence.
-- Only rows with a NULL parent_message_id are updated; messages that
-- already have a parent (from branching or newer code paths) are left
-- untouched. The CTE uses a window function to find each message's
-- chronological predecessor within the same thread.

UPDATE chat_messages dst
SET parent_message_id = src.prev_id
FROM (
    SELECT id,
           LAG(id) OVER (
               PARTITION BY thread_id
               ORDER BY created_at, id
           ) AS prev_id
    FROM chat_messages
) src
WHERE dst.id = src.id
  AND dst.parent_message_id IS NULL
  AND src.prev_id IS NOT NULL;

-- Index to accelerate sibling queries used by branch-switch and the
-- frontend conversation tree. Only added if not already present.
CREATE INDEX IF NOT EXISTS idx_chat_messages_parent
    ON chat_messages(thread_id, parent_message_id);
