-- DEF-009: Convert chat_messages.embedding from TEXT to vector type when pgvector is installed.
-- Uses a DO block so the ALTER is a no-op on installations without the pgvector extension,
-- and also skips gracefully if the column is already of type vector.
-- Does NOT create any index; index creation remains a deliberate operational decision.
DO $$
BEGIN
    -- Only proceed when the pgvector extension is present.
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector') THEN
        -- Skip if the column is already vector type (idempotent re-run safety).
        IF NOT EXISTS (
            SELECT 1
            FROM information_schema.columns
            WHERE table_name = 'chat_messages'
              AND column_name = 'embedding'
              AND data_type = 'USER-DEFINED'
              AND udt_name = 'vector'
        ) THEN
            ALTER TABLE chat_messages
                ALTER COLUMN embedding TYPE vector
                USING (CASE WHEN embedding IS NULL THEN NULL
                            ELSE embedding::vector END);
        END IF;
    END IF;
END;
$$;
