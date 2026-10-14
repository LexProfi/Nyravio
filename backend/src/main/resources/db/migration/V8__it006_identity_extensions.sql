CREATE TABLE trusted_devices (
    id            VARCHAR(255) NOT NULL,
    user_id       VARCHAR(255) NOT NULL,
    tenant_id     VARCHAR(128) NOT NULL,
    token_hash    VARCHAR(64)  NOT NULL,
    device_name   VARCHAR(255),
    user_agent    VARCHAR(512),
    ip_address    VARCHAR(45),
    expires_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at  TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_trusted_devices PRIMARY KEY (id),
    CONSTRAINT fk_trusted_devices_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT uq_trusted_devices_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_trusted_devices_user_id ON trusted_devices(user_id);
CREATE INDEX idx_trusted_devices_expires_at ON trusted_devices(expires_at);

CREATE TABLE password_reset_tokens (
    id          VARCHAR(255) NOT NULL,
    user_id     VARCHAR(255) NOT NULL,
    tenant_id   VARCHAR(128) NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL,
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at     TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_password_reset_tokens PRIMARY KEY (id),
    CONSTRAINT fk_password_reset_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT uq_password_reset_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_password_reset_user_id ON password_reset_tokens(user_id);
CREATE INDEX idx_password_reset_expires ON password_reset_tokens(expires_at);

CREATE TABLE password_history (
    id            VARCHAR(255) NOT NULL,
    user_id       VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_password_history PRIMARY KEY (id),
    CONSTRAINT fk_password_history_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX idx_password_history_user_id ON password_history(user_id);

CREATE TABLE sessions (
    id                  VARCHAR(255) NOT NULL,
    user_id             VARCHAR(255) NOT NULL,
    tenant_id           VARCHAR(128) NOT NULL,
    refresh_token_jti   VARCHAR(255) NOT NULL,
    access_token_jti    VARCHAR(255) NOT NULL,
    user_agent          VARCHAR(512),
    ip_address          VARCHAR(45),
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    last_active_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_sessions PRIMARY KEY (id),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT uq_sessions_refresh_jti UNIQUE (refresh_token_jti),
    CONSTRAINT uq_sessions_access_jti UNIQUE (access_token_jti)
);

CREATE INDEX idx_sessions_user_tenant ON sessions(user_id, tenant_id);
CREATE INDEX idx_sessions_expires ON sessions(expires_at);

CREATE TABLE password_reset_rate_limits (
    id            VARCHAR(255) NOT NULL,
    tenant_id     VARCHAR(128) NOT NULL,
    email_hash    VARCHAR(64)  NOT NULL,
    window_start  TIMESTAMP WITH TIME ZONE NOT NULL,
    attempt_count INT NOT NULL DEFAULT 1,
    CONSTRAINT pk_pw_reset_rate_limits PRIMARY KEY (id),
    CONSTRAINT uq_pw_reset_rate_email_window UNIQUE (tenant_id, email_hash, window_start)
);

CREATE INDEX idx_pw_reset_rate_window ON password_reset_rate_limits(window_start);

ALTER TABLE users ADD COLUMN api_key_expires_at TIMESTAMP WITH TIME ZONE;
