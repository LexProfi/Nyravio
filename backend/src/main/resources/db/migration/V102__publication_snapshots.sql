-- A live link cannot be upgraded by copying today's conversation without consent.
UPDATE chat_threads SET share_id=NULL, share_ciphertext=NULL, share_expires_at=NULL,
    publication_id=NULL, share_expired=FALSE WHERE publication_id IS NOT NULL;

CREATE TABLE chat_publications (
    thread_id VARCHAR(255) PRIMARY KEY REFERENCES chat_threads(id) ON DELETE CASCADE,
    tenant_id VARCHAR(128) NOT NULL,
    captured_at TIMESTAMP WITH TIME ZONE NOT NULL,
    include_canvas BOOLEAN NOT NULL,
    payload TEXT NOT NULL
);
