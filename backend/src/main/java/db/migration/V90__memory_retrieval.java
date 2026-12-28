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

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Convert the derived index in bounded batches, leaving facts and encoder keys untouched. */
public class V90__memory_retrieval extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws SQLException {
        Connection db = context.getConnection();
        boolean postgres = "PostgreSQL".equals(db.getMetaData().getDatabaseProductName());
        try (var sql = db.createStatement()) {
            boolean nativeVectors = false;
            if (postgres) {
                try (var rs = sql.executeQuery("SELECT 1 FROM pg_extension WHERE extname='vector'")) {
                    nativeVectors = rs.next();
                }
                sql.execute("""
                        CREATE FUNCTION memory_terms(body text) RETURNS text[]
                        LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
                          SELECT ARRAY(SELECT DISTINCT token[1] FROM regexp_matches(
                            lower(normalize(body, NFC)),
                            '[.]?[[:alnum:]]+(?:[._-][[:alnum:]]+)*(?:[+][+]|#)?', 'g') token)
                        $$
                        """);
                sql.execute("""
                        ALTER TABLE user_facts ADD COLUMN search_terms text[]
                        GENERATED ALWAYS AS (memory_terms(content)) STORED
                        """);
                sql.execute("""
                        CREATE INDEX idx_memory_terms ON user_facts USING gin (search_terms)
                        WHERE NOT forgotten
                        """);
            }
            String type = nativeVectors ? "vector" : "text";
            sql.execute("ALTER TABLE memory_fact_vectors ADD COLUMN converted " + type);
            convert(db, type);
            // Corrupt or zero vectors have no cosine direction. Recall queues their facts for repair.
            sql.execute("DELETE FROM memory_fact_vectors WHERE converted IS NULL");
            sql.execute("ALTER TABLE memory_fact_vectors ALTER COLUMN converted SET NOT NULL");
            sql.execute("ALTER TABLE memory_fact_vectors DROP COLUMN embedding");
            sql.execute("ALTER TABLE memory_fact_vectors RENAME COLUMN converted TO embedding");
        }
    }

    private static void convert(Connection db, String type) throws SQLException {
        try (var read = db.prepareStatement("SELECT fact_id,dimensions,embedding FROM memory_fact_vectors");
             var write = db.prepareStatement("UPDATE memory_fact_vectors SET converted=cast(? as " + type
                     + ") WHERE fact_id=?")) {
            read.setFetchSize(64);
            try (var rows = read.executeQuery()) {
                int pending = 0;
                while (rows.next()) {
                    int size = rows.getInt(2);
                    byte[] bytes = rows.getBytes(3);
                    if (size <= 0 || bytes.length != 4L * size) continue;
                    float[] vector = new float[size];
                    ByteBuffer.wrap(bytes).asFloatBuffer().get(vector);
                    boolean valid = true, nonzero = false;
                    for (float value : vector) {
                        valid &= Float.isFinite(value);
                        nonzero |= value != 0;
                    }
                    if (!valid || !nonzero) continue;
                    write.setString(1, Arrays.toString(vector));
                    write.setString(2, rows.getString(1));
                    write.addBatch();
                    if (++pending % 64 == 0) write.executeBatch();
                }
                write.executeBatch();
            }
        }
    }
}
