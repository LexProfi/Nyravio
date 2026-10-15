CREATE TABLE chat_threads (
    id                      VARCHAR(255) NOT NULL,
    tenant_id               VARCHAR(128) NOT NULL,
    owner_id                VARCHAR(255) NOT NULL,
    project_id              VARCHAR(255),
    title                   VARCHAR(500),
    pinned                  BOOLEAN NOT NULL DEFAULT FALSE,
    archived                BOOLEAN NOT NULL DEFAULT FALSE,
    model_id                VARCHAR(255),
    share_id                VARCHAR(255),
    system_prompt_override  TEXT,
    metadata                TEXT,
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (owner_id)  REFERENCES users(id),
    UNIQUE (share_id)
);

CREATE INDEX idx_chat_threads_owner ON chat_threads(tenant_id, owner_id, archived, updated_at);
CREATE INDEX idx_chat_threads_tenant ON chat_threads(tenant_id);

CREATE TABLE chat_messages (
    id                  VARCHAR(255) NOT NULL,
    thread_id           VARCHAR(255) NOT NULL,
    tenant_id           VARCHAR(128) NOT NULL,
    role                VARCHAR(16) NOT NULL,
    content             TEXT,
    content_type        VARCHAR(64) NOT NULL DEFAULT 'text/plain',
    tool_calls          TEXT,
    tool_call_id        VARCHAR(255),
    parent_message_id   VARCHAR(255),
    token_count         INTEGER,
    model_id            VARCHAR(255),
    finish_reason       VARCHAR(64),
    metadata            TEXT,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (thread_id) REFERENCES chat_threads(id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id)
);

CREATE INDEX idx_chat_messages_thread ON chat_messages(thread_id, created_at);
CREATE INDEX idx_chat_messages_tenant ON chat_messages(tenant_id);
