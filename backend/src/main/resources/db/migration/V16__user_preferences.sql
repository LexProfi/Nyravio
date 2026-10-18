CREATE TABLE user_preferences (
    id                          VARCHAR(255)  NOT NULL PRIMARY KEY,
    tenant_id                   VARCHAR(128)  NOT NULL REFERENCES tenants(id),
    user_id                     VARCHAR(255)  NOT NULL REFERENCES users(id),
    custom_instructions         TEXT,
    verbosity                   VARCHAR(32),
    formality                   VARCHAR(32),
    code_style                  VARCHAR(32),
    preferred_response_language VARCHAR(64),
    updated_at                  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX idx_user_preferences_tenant_user ON user_preferences(tenant_id, user_id);
