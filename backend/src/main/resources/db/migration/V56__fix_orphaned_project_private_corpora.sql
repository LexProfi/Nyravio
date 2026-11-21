-- Fix corpora orphaned by V55 SET NULL cascade: they lost their project_id
-- but retained scope = 'PROJECT_PRIVATE', making them inaccessible.
-- Reclaim them as USER_PRIVATE so owners can still reach them.
UPDATE corpora
   SET scope = 'USER_PRIVATE'
 WHERE project_id IS NULL
   AND scope = 'PROJECT_PRIVATE';

-- Clear stale project_id references in user_facts (no FK constraint).
UPDATE user_facts
   SET project_id = NULL
 WHERE project_id IS NOT NULL
   AND project_id NOT IN (SELECT id FROM projects);
