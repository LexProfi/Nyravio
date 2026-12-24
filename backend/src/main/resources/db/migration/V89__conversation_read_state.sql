-- Existing conversations start read. Only committed answers advance the marker.
ALTER TABLE chat_threads ADD COLUMN unread_answer_id VARCHAR(255);
ALTER TABLE chat_threads ADD COLUMN read_revision BIGINT DEFAULT 0 NOT NULL;
