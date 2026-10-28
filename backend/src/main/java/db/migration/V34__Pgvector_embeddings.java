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

/**
 * Adds the embedding column to document_chunks.
 *
 * <p>On PostgreSQL: enables the pgvector extension, adds a typed
 * {@code vector(1536)} column, and creates an HNSW index for
 * cosine similarity search.
 *
 * <p>On H2 (tests): adds a TEXT column as a fallback. Vector
 * operations are tested via mocking at the service layer.
 */
public class V34__Pgvector_embeddings extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();

        try (Statement stmt = context.getConnection().createStatement()) {
            if (productName.contains("PostgreSQL")) {
                stmt.execute("CREATE EXTENSION IF NOT EXISTS vector");
                stmt.execute(
                        "ALTER TABLE document_chunks ADD COLUMN embedding vector(1536)");
                stmt.execute(
                        "CREATE INDEX idx_document_chunks_embedding "
                        + "ON document_chunks USING hnsw "
                        + "(embedding vector_cosine_ops)");
            } else {
                // H2 or other databases — TEXT column for serialized vectors
                stmt.execute(
                        "ALTER TABLE document_chunks ADD COLUMN embedding TEXT");
            }
        }
    }
}
