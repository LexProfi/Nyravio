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
 * Adds an embedding column to chat_messages for semantic conversation search.
 *
 * <p>On PostgreSQL with pgvector: typed vector column with HNSW index.
 * On other databases: TEXT column (JVector handles in-memory search).
 */
public class V52__Chat_message_embeddings extends BaseJavaMigration {

    private static final Logger log = LoggerFactory.getLogger(V52__Chat_message_embeddings.class);
    private static final int DEFAULT_DIMENSIONS = 1536;

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();

        int dimensions = resolveConfiguredDimensions();
        Connection conn = context.getConnection();

        try (Statement stmt = conn.createStatement()) {
            if (productName.contains("PostgreSQL") && hasPgvector(conn)) {
                stmt.execute(
                        "ALTER TABLE chat_messages ADD COLUMN embedding vector("
                        + dimensions + ")");
                stmt.execute(
                        "CREATE INDEX idx_chat_messages_embedding "
                        + "ON chat_messages USING hnsw "
                        + "(embedding vector_cosine_ops)");
                log.info("V52: chat_messages embedding vector({}) column + HNSW index added",
                        dimensions);
            } else {
                stmt.execute(
                        "ALTER TABLE chat_messages ADD COLUMN embedding TEXT");
                log.info("V52: chat_messages embedding TEXT column added (embedded mode)");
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

    private static boolean hasPgvector(Connection conn) {
        Savepoint sp = null;
        try {
            sp = conn.setSavepoint("pgvector_check_v52");
            try (Statement stmt = conn.createStatement();
                 var rs = stmt.executeQuery(
                    "SELECT 1 FROM pg_extension WHERE extname = 'vector'")) {
                boolean exists = rs.next();
                conn.releaseSavepoint(sp);
                return exists;
            }
        } catch (SQLException e) {
            if (sp != null) {
                try { conn.rollback(sp); } catch (SQLException ignored) {}
            }
            return false;
        }
    }
}
