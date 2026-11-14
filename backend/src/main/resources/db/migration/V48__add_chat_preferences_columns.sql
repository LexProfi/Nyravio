-- V48: Add chat preference fields to user_preferences
-- Spec: user-settings §3.3 (chat preferences) + chat-experience §5.5.5 (thinking block)

ALTER TABLE user_preferences ADD COLUMN send_behavior VARCHAR(32);
ALTER TABLE user_preferences ADD COLUMN message_font_size VARCHAR(32);
ALTER TABLE user_preferences ADD COLUMN code_block_theme VARCHAR(32);
ALTER TABLE user_preferences ADD COLUMN auto_title_enabled BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN auto_scroll_enabled BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN notification_sound BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN thinking_block_default VARCHAR(32);
