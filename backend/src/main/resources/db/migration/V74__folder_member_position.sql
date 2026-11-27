-- FOLDER-01/03: Add explicit position ordering to folder_members.
-- Position provides stable, deterministic ordering with addedAt as tie-breaker.
ALTER TABLE folder_members ADD COLUMN position INTEGER NOT NULL DEFAULT 0;

-- Initialize positions from existing addedAt ordering within each folder.
UPDATE folder_members fm SET position = sub.rn - 1
FROM (
    SELECT id, ROW_NUMBER() OVER (
        PARTITION BY folder_id ORDER BY added_at ASC, id ASC
    ) AS rn
    FROM folder_members
) sub
WHERE fm.id = sub.id;

-- Index on owner_id for deleteByItemIdAndTenantIdAndOwnerId queries.
CREATE INDEX IF NOT EXISTS idx_folder_member_owner ON folder_members(owner_id);
