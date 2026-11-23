-- Add embedding column to chat_messages for semantic search/RAG.
-- The ChatMessage entity declares this column but no prior migration created it.
ALTER TABLE chat_messages ADD COLUMN IF NOT EXISTS embedding TEXT;
