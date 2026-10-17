CREATE TABLE folders (
    id                VARCHAR(255) NOT NULL PRIMARY KEY,
    tenant_id         VARCHAR(128) NOT NULL REFERENCES tenants(id),
    owner_id          VARCHAR(255) NOT NULL REFERENCES users(id),
    name              VARCHAR(255) NOT NULL,
    parent_folder_id  VARCHAR(255) REFERENCES folders(id) ON DELETE CASCADE,
    position          INTEGER NOT NULL DEFAULT 0,
    expanded          BOOLEAN NOT NULL DEFAULT TRUE,
    items             TEXT,
    data              TEXT,
    meta              TEXT,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_folders_owner ON folders(tenant_id, owner_id);
CREATE INDEX idx_folders_parent ON folders(parent_folder_id);
