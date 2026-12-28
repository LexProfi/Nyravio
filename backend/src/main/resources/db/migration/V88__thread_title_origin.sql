-- Existing nonempty titles have unknown authorship and must be preserved.
ALTER TABLE chat_threads ADD COLUMN title_origin VARCHAR(16)
    CHECK (title_origin IN ('LOCAL', 'LOCAL_FINAL', 'GENERATED', 'MANUAL'));
UPDATE chat_threads SET title_origin = 'MANUAL' WHERE btrim(title) <> '';
