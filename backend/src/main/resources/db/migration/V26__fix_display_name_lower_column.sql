-- Fix-up migration for display_name_lower on personal_tool_servers.
--
-- V21 was edited multiple times after initial application, so existing
-- databases may have the column in one of several states:
--   (a) plain nullable VARCHAR(100)  — correct (latest V21)
--   (b) GENERATED ALWAYS AS (LOWER(display_name)) STORED — older V21
--   (c) GENERATED ALWAYS AS (LOWER(display_name)) — intermediate V21
--   (d) column missing, expression index only — earliest V21
--
-- This migration normalises to state (a): plain nullable VARCHAR(100),
-- application-maintained. It is safe to run on databases already in (a).

-- Step 1: Drop the unique index — needed before column alterations.
DROP INDEX IF EXISTS idx_personal_tool_servers_name;

-- Step 2: Drop the column entirely (handles generated or plain).
ALTER TABLE personal_tool_servers DROP COLUMN IF EXISTS display_name_lower;

-- Step 3: Re-add as a plain column.
ALTER TABLE personal_tool_servers
    ADD COLUMN display_name_lower VARCHAR(100);

-- Step 4: Back-fill existing rows.
UPDATE personal_tool_servers
   SET display_name_lower = LOWER(display_name)
 WHERE display_name_lower IS NULL;

-- Step 5: Recreate the unique index.
CREATE UNIQUE INDEX idx_personal_tool_servers_name
    ON personal_tool_servers (tenant_id, user_id, display_name_lower);
