-- V49: Add per-category notification preference columns to user_preferences
-- Per-category notification preferences

ALTER TABLE user_preferences ADD COLUMN notify_shared_conversation BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN notify_system_announcements BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN notify_quota_warnings BOOLEAN;
