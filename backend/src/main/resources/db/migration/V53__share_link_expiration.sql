-- Share links now support optional time-based expiration.
-- When share_expires_at is set, the link becomes inaccessible after that instant.
-- NULL means the link does not expire (revocation is the only way to disable).
ALTER TABLE chat_threads ADD COLUMN share_expires_at TIMESTAMP WITH TIME ZONE;
