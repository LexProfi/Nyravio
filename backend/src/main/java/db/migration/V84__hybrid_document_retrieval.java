/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V84__hybrid_document_retrieval extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        try (Statement statement = context.getConnection().createStatement()) {
            statement.execute("""
                    ALTER TABLE document_chunks ADD COLUMN embedding_space_key VARCHAR(64)
                    """);
            statement.execute("""
                    CREATE INDEX idx_document_chunks_embedding_space
                    ON document_chunks (tenant_id, corpus_id, embedding_space_key)
                    """);
            if ("PostgreSQL".equals(context.getConnection().getMetaData().getDatabaseProductName())) {
                statement.execute("""
                        CREATE INDEX idx_document_chunks_lexical
                        ON document_chunks USING GIN (to_tsvector('simple', text_content))
                        """);
            }
        }
    }
}
