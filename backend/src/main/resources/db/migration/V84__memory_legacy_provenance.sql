-- V84: Forward-fill legacy provenance fields with safe defaults.
--
-- Facts created before provenance tracking get 'unknown' markers so
-- downstream queries and exports never encounter NULL provenance.
-- This is a non-destructive update: existing non-null values are preserved.

UPDATE user_facts SET origin_author = 'unknown'
  WHERE origin_author IS NULL OR origin_author = '';

UPDATE user_facts SET extraction_method = 'unknown'
  WHERE extraction_method IS NULL OR extraction_method = '';
