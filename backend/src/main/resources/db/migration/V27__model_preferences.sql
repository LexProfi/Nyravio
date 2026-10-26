-- Model selection preferences: auto-routing toggle and personal default model
ALTER TABLE user_preferences ADD COLUMN auto_routing_enabled BOOLEAN;
ALTER TABLE user_preferences ADD COLUMN personal_default_model_id VARCHAR(255);
