-- Durable MCP/side-effect command ledger and append-only event audit.
-- Command IDs prevent execution across concurrent application replicas.
CREATE TABLE tool_execution_ledger (
    id              VARCHAR(64) NOT NULL PRIMARY KEY,
    tenant_id       VARCHAR(128) NOT NULL REFERENCES tenants(id),
    actor_id        VARCHAR(255) NOT NULL,
    execution_id    VARCHAR(255) NOT NULL,
    tool_call_id    VARCHAR(255) NOT NULL,
    tool_name       VARCHAR(500) NOT NULL,
    payload_hash    VARCHAR(64) NOT NULL,
    state           VARCHAR(20) NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at      TIMESTAMP WITH TIME ZONE,
    finished_at     TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_tool_execution_state CHECK (state IN (
        'RESERVED','STARTED','SUCCEEDED','FAILED','DENIED','CANCELLED','UNKNOWN'))
);
CREATE INDEX idx_tool_execution_tenant_actor
    ON tool_execution_ledger(tenant_id, actor_id, created_at);
CREATE INDEX idx_tool_execution_recovery
    ON tool_execution_ledger(state, updated_at);

CREATE TABLE tool_execution_events (
    id              VARCHAR(36) NOT NULL PRIMARY KEY,
    tenant_id       VARCHAR(128) NOT NULL REFERENCES tenants(id),
    actor_id        VARCHAR(255),
    execution_id    VARCHAR(64) REFERENCES tool_execution_ledger(id),
    tool_call_id    VARCHAR(255),
    tool_name       VARCHAR(500),
    outcome         VARCHAR(20) NOT NULL,
    event_type      VARCHAR(64) NOT NULL,
    recorded_at     TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_tool_execution_events_tenant_time
    ON tool_execution_events(tenant_id, recorded_at);
CREATE INDEX idx_tool_execution_events_execution
    ON tool_execution_events(execution_id, recorded_at);
