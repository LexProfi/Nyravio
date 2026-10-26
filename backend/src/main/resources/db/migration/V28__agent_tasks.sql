-- Agent orchestration: persistent task tracking with step history.

CREATE TABLE agent_tasks (
    id                      VARCHAR(36)  NOT NULL PRIMARY KEY,
    tenant_id               VARCHAR(128) NOT NULL REFERENCES tenants(id),
    owner_id                VARCHAR(255) NOT NULL,
    thread_id               VARCHAR(255) NOT NULL REFERENCES chat_threads(id) ON DELETE CASCADE,
    parent_message_id       VARCHAR(255),
    model_id                VARCHAR(255),
    state                   VARCHAR(32)  NOT NULL,
    execution_mode          VARCHAR(16)  NOT NULL DEFAULT 'INLINE',
    iteration_count         INTEGER      NOT NULL DEFAULT 0,
    total_tool_calls        INTEGER      NOT NULL DEFAULT 0,
    max_iterations          INTEGER      NOT NULL DEFAULT 25,
    max_wall_clock_seconds  BIGINT       NOT NULL DEFAULT 300,
    max_tool_calls          INTEGER      NOT NULL DEFAULT 50,
    cancellation_reason     TEXT,
    error_detail            TEXT,
    started_at              TIMESTAMP WITH TIME ZONE,
    completed_at            TIMESTAMP WITH TIME ZONE,
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_agent_tasks_tenant_thread ON agent_tasks(tenant_id, thread_id);
CREATE INDEX idx_agent_tasks_tenant_owner  ON agent_tasks(tenant_id, owner_id);

CREATE TABLE agent_task_steps (
    id                VARCHAR(36)  NOT NULL PRIMARY KEY,
    task_id           VARCHAR(36)  NOT NULL REFERENCES agent_tasks(id) ON DELETE CASCADE,
    tenant_id         VARCHAR(128) NOT NULL,
    step_number       INTEGER      NOT NULL,
    step_type         VARCHAR(32)  NOT NULL,
    status            VARCHAR(16)  NOT NULL,
    tool_name         VARCHAR(255),
    arguments_summary TEXT,
    result_summary    TEXT,
    content           TEXT,
    error_detail      TEXT,
    duration_ms       BIGINT,
    input_tokens      INTEGER,
    output_tokens     INTEGER,
    started_at        TIMESTAMP WITH TIME ZONE,
    completed_at      TIMESTAMP WITH TIME ZONE,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_agent_task_steps_task   ON agent_task_steps(task_id, step_number);
CREATE INDEX idx_agent_task_steps_tenant ON agent_task_steps(tenant_id, task_id);
