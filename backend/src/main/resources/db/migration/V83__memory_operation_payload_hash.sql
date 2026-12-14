-- Payload binding for memory operation replay safety.
-- Stores a SHA-256 hash of the canonical operation parameters so
-- replay verification can detect operationId collisions.
ALTER TABLE memory_operation_outcomes
    ADD COLUMN payload_hash VARCHAR(64);
