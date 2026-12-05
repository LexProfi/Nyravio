-- V79: Authoritative source identity on user_facts and domain-level operation idempotency ledger.

-- Source identity columns: link facts to the authoritative user message that produced them.
ALTER TABLE user_facts ADD COLUMN source_message_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN source_conversation_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN origin_operation_id VARCHAR(64);

CREATE INDEX idx_user_facts_source_msg ON user_facts (source_message_id);
CREATE INDEX idx_user_facts_origin_op ON user_facts (origin_operation_id);

-- Backfill source_conversation_id from existing conversation_id for tool-extracted facts.
UPDATE user_facts
   SET source_conversation_id = conversation_id
 WHERE conversation_id IS NOT NULL
   AND extraction_method = 'tool_extraction';

-- Domain-level operation idempotency ledger for personal memory.
-- The id column is a SHA-256 hash of (tenant, user, command, source message, content, scope)
-- and serves as the domain identity key — PK uniqueness enforces idempotency.
CREATE TABLE memory_operation_ledger (
    id                VARCHAR(64)  NOT NULL PRIMARY KEY,
    tenant_id         VARCHAR(128) NOT NULL,
    user_id           VARCHAR(255) NOT NULL,
    command_type      VARCHAR(16)  NOT NULL,
    source_message_id VARCHAR(255) NOT NULL,
    content_hash      VARCHAR(64)  NOT NULL,
    scope_key         VARCHAR(255) NOT NULL DEFAULT '',
    outcome           VARCHAR(32)  NOT NULL,
    result_fact_id    VARCHAR(255),
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_mem_op_lookup
    ON memory_operation_ledger (tenant_id, user_id, source_message_id);
