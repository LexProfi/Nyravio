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

import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts chat_messages.embedding from TEXT to native pgvector {@code vector}
 * type when the pgvector extension is installed.
 *
 * <p>On H2 or databases without pgvector: no-op. The TEXT column remains
 * unchanged, and embedded JVector handles similarity search.
 *
 * <p>This replaced the original SQL-based V63 migration which used PL/pgSQL
 * {@code DO $$} blocks that H2 cannot parse.
 */
public class V63__Convert_embedding_column_to_vector extends BaseJavaMigration {

    private static final Logger log =
            LoggerFactory.getLogger(V63__Convert_embedding_column_to_vector.class);

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();

        if (!productName.contains("PostgreSQL")) {
            log.info("V63: not PostgreSQL ({}), skipping vector column conversion",
                    productName);
            return;
        }

        try (Statement stmt = context.getConnection().createStatement()) {
            // Check if pgvector extension exists
            boolean hasPgvector;
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT COUNT(*) FROM pg_extension WHERE extname = 'vector'")) {
                rs.next();
                hasPgvector = rs.getInt(1) > 0;
            }

            if (!hasPgvector) {
                log.info("V63: pgvector extension not installed, skipping conversion");
                return;
            }

            // Check if the column is already vector type (idempotent re-run safety)
            boolean alreadyVector;
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT udt_name FROM information_schema.columns "
                            + "WHERE table_name = 'chat_messages' "
                            + "AND column_name = 'embedding'")) {
                alreadyVector = rs.next() && "vector".equals(rs.getString(1));
            }

            if (alreadyVector) {
                log.info("V63: chat_messages.embedding is already vector type, skipping");
                return;
            }

            stmt.execute("ALTER TABLE chat_messages "
                    + "ALTER COLUMN embedding TYPE vector "
                    + "USING (CASE WHEN embedding IS NULL THEN NULL "
                    + "ELSE embedding::vector END)");
            log.info("V63: converted chat_messages.embedding from TEXT to vector");
        }
    }
}
