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

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds the embedding column to document_chunks.
 *
 * <p>On PostgreSQL with pgvector installed: enables the pgvector
 * extension, adds a typed {@code vector(1536)} column, and creates
 * an HNSW index for cosine similarity search.
 *
 * <p>On PostgreSQL without pgvector, H2 or other databases: adds a
 * TEXT column as a fallback. Vector search uses the embedded JVector
 * index instead of native pgvector operators.
 */
public class V34__Pgvector_embeddings extends BaseJavaMigration {

    private static final Logger log = LoggerFactory.getLogger(V34__Pgvector_embeddings.class);
    private static final int DEFAULT_DIMENSIONS = 1536;

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();

        int dimensions = resolveConfiguredDimensions();

        Connection conn = context.getConnection();
        try (Statement stmt = conn.createStatement()) {
            if (productName.contains("PostgreSQL") && tryEnablePgvector(conn)) {
                stmt.execute(
                        "ALTER TABLE document_chunks ADD COLUMN embedding vector("
                        + dimensions + ")");
                stmt.execute(
                        "CREATE INDEX idx_document_chunks_embedding "
                        + "ON document_chunks USING hnsw "
                        + "(embedding vector_cosine_ops)");
                log.info("V34: pgvector extension enabled — vector({}) column + HNSW index",
                        dimensions);
            } else {
                stmt.execute(
                        "ALTER TABLE document_chunks ADD COLUMN embedding TEXT");
                if (productName.contains("PostgreSQL")) {
                    log.warn("V34: pgvector extension not available — "
                            + "using TEXT column with embedded JVector index. "
                            + "Install pgvector for native vector search performance.");
                }
            }
        }
    }

    private static int resolveConfiguredDimensions() {
        String envValue = System.getenv("NYRAVIO_EMBEDDING_DIMENSIONS");
        if (envValue != null && !envValue.isBlank()) {
            try {
                int dim = Integer.parseInt(envValue.strip());
                if (dim > 0 && dim <= 4096) {
                    return dim;
                }
            } catch (NumberFormatException ignored) {
            }
            log.warn("Invalid NYRAVIO_EMBEDDING_DIMENSIONS={}, using default 1536", envValue);
        }
        return DEFAULT_DIMENSIONS;
    }

    private static boolean tryEnablePgvector(Connection conn) {
        Savepoint sp = null;
        try {
            sp = conn.setSavepoint("pgvector_probe");
            try (Statement s = conn.createStatement()) {
                s.execute("CREATE EXTENSION IF NOT EXISTS vector");
            }
            conn.releaseSavepoint(sp);
            return true;
        } catch (SQLException e) {
            log.info("pgvector extension not available: {}", e.getMessage());
            if (sp != null) {
                try {
                    conn.rollback(sp);
                } catch (SQLException rollbackEx) {
                    log.debug("Savepoint rollback after pgvector probe: {}",
                            rollbackEx.getMessage());
                }
            }
            return false;
        }
    }
}
