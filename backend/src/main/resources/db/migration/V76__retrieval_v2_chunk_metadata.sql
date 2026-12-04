-- Retrieval Engine v2: chunk metadata extension and corpus generation lifecycle.
--
-- document_chunks: embedding identity, extraction locators, generation tracking.
-- corpora: generation lifecycle counters for atomic index publication.

ALTER TABLE document_chunks ADD COLUMN embedding_space_key VARCHAR(255);
ALTER TABLE document_chunks ADD COLUMN extraction_version VARCHAR(64);
ALTER TABLE document_chunks ADD COLUMN start_codepoint INT;
ALTER TABLE document_chunks ADD COLUMN end_codepoint INT;
ALTER TABLE document_chunks ADD COLUMN generation_id BIGINT;

CREATE INDEX idx_dc_embedding_space ON document_chunks(tenant_id, embedding_space_key);
CREATE INDEX idx_dc_generation ON document_chunks(corpus_id, generation_id);

ALTER TABLE corpora ADD COLUMN current_generation_id BIGINT NOT NULL DEFAULT 0;
ALTER TABLE corpora ADD COLUMN generation_sequence BIGINT NOT NULL DEFAULT 0;
