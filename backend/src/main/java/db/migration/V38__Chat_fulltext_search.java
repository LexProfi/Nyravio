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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class V38__Chat_fulltext_search extends BaseJavaMigration {

    private static final Logger log = LoggerFactory.getLogger(V38__Chat_fulltext_search.class);

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();

        if (!productName.contains("PostgreSQL")) {
            log.info("V38: non-PostgreSQL database — skipping FTS setup "
                    + "(FallbackKeywordSearchStrategy will use LIKE queries)");
            return;
        }

        try (Statement stmt = context.getConnection().createStatement()) {
            stmt.execute("ALTER TABLE chat_messages "
                    + "ADD COLUMN search_vector tsvector");

            stmt.execute("ALTER TABLE chat_threads "
                    + "ADD COLUMN search_vector tsvector");

            stmt.execute(
                    "CREATE OR REPLACE FUNCTION chat_messages_search_vector_update() "
                    + "RETURNS trigger AS $$ "
                    + "BEGIN "
                    + "NEW.search_vector := "
                    + "to_tsvector('english', COALESCE(NEW.content, '')) "
                    + "|| to_tsvector('simple', COALESCE(NEW.content, '')); "
                    + "RETURN NEW; "
                    + "END; "
                    + "$$ LANGUAGE plpgsql");

            stmt.execute(
                    "CREATE TRIGGER chat_messages_search_vector_trigger "
                    + "BEFORE INSERT OR UPDATE OF content ON chat_messages "
                    + "FOR EACH ROW "
                    + "EXECUTE FUNCTION chat_messages_search_vector_update()");

            stmt.execute(
                    "CREATE OR REPLACE FUNCTION chat_threads_search_vector_update() "
                    + "RETURNS trigger AS $$ "
                    + "BEGIN "
                    + "NEW.search_vector := "
                    + "to_tsvector('english', COALESCE(NEW.title, '')) "
                    + "|| to_tsvector('simple', COALESCE(NEW.title, '')); "
                    + "RETURN NEW; "
                    + "END; "
                    + "$$ LANGUAGE plpgsql");

            stmt.execute(
                    "CREATE TRIGGER chat_threads_search_vector_trigger "
                    + "BEFORE INSERT OR UPDATE OF title ON chat_threads "
                    + "FOR EACH ROW "
                    + "EXECUTE FUNCTION chat_threads_search_vector_update()");

            stmt.execute(
                    "UPDATE chat_messages SET search_vector = "
                    + "to_tsvector('english', COALESCE(content, '')) "
                    + "|| to_tsvector('simple', COALESCE(content, ''))");

            stmt.execute(
                    "UPDATE chat_threads SET search_vector = "
                    + "to_tsvector('english', COALESCE(title, '')) "
                    + "|| to_tsvector('simple', COALESCE(title, ''))");

            stmt.execute(
                    "CREATE INDEX idx_chat_messages_search "
                    + "ON chat_messages USING gin(search_vector)");

            stmt.execute(
                    "CREATE INDEX idx_chat_threads_search "
                    + "ON chat_threads USING gin(search_vector)");

            log.info("V38: PostgreSQL FTS setup complete — "
                    + "tsvector columns, triggers, and GIN indexes created");
        }
    }
}
