ALTER TABLE document_chunks ADD COLUMN extraction_version varchar(64);
ALTER TABLE document_chunks ADD COLUMN source_code_point_offset integer;
CREATE INDEX idx_document_chunks_citation
    ON document_chunks (tenant_id, corpus_id, file_id, extraction_version, source_code_point_offset);
