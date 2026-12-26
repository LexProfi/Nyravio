-- Only explicitly related assertions compete for a single current value.
ALTER TABLE user_facts ADD COLUMN single_value_key VARCHAR(96);
