-- Derived work scheduling must never change the fact version or editing timestamps.
ALTER TABLE user_facts ADD COLUMN index_attempt_at TIMESTAMP WITH TIME ZONE;
