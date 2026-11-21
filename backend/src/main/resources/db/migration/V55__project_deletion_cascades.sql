-- Fix foreign key constraints to allow project deletion without 500 errors.
-- prompts and corpora get SET NULL (they can exist without a project).
-- corpus_bindings get CASCADE (they are meaningless without the project).

-- prompts.project_id: drop RESTRICT, add SET NULL
ALTER TABLE prompts DROP CONSTRAINT IF EXISTS prompts_project_id_fkey;
ALTER TABLE prompts ADD CONSTRAINT prompts_project_id_fkey
    FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE SET NULL;

-- corpora.project_id: drop RESTRICT, add SET NULL
ALTER TABLE corpora DROP CONSTRAINT IF EXISTS corpora_project_id_fkey;
ALTER TABLE corpora ADD CONSTRAINT corpora_project_id_fkey
    FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE SET NULL;

-- corpus_bindings.project_id: drop RESTRICT, add CASCADE
ALTER TABLE corpus_bindings DROP CONSTRAINT IF EXISTS corpus_bindings_project_id_fkey;
ALTER TABLE corpus_bindings ADD CONSTRAINT corpus_bindings_project_id_fkey
    FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE;
