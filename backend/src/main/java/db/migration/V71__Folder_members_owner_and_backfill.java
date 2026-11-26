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

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class V71__Folder_members_owner_and_backfill extends BaseJavaMigration {

    private static final Logger log =
            LoggerFactory.getLogger(V71__Folder_members_owner_and_backfill.class);

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();
        boolean isPostgres = productName.contains("PostgreSQL");

        try (Statement stmt = context.getConnection().createStatement()) {
            stmt.execute("ALTER TABLE folder_members ADD COLUMN owner_id VARCHAR(255)");

            stmt.execute(
                    "UPDATE folder_members SET owner_id = ("
                            + "SELECT f.owner_id FROM folders f WHERE f.id = folder_members.folder_id"
                            + ")");

            if (isPostgres) {
                backfillFromJson(stmt);
            }

            stmt.execute("DELETE FROM folder_members WHERE owner_id IS NULL");

            stmt.execute("ALTER TABLE folder_members ALTER COLUMN owner_id SET NOT NULL");

            if (isPostgres) {
                deduplicatePerOwner(stmt);
            }

            dropConstraintSafe(stmt, isPostgres, "folder_members", "uq_folder_member_cross_folder");

            stmt.execute(
                    "ALTER TABLE folder_members ADD CONSTRAINT uq_folder_member_per_owner "
                            + "UNIQUE (tenant_id, owner_id, item_type, item_id)");

            stmt.execute(
                    "CREATE INDEX idx_folder_member_owner ON folder_members (tenant_id, owner_id)");
        }

        log.info("V71: folder_members owner_id column added, backfilled, constraints updated");
    }

    private void backfillFromJson(Statement stmt) throws Exception {
        int inserted = stmt.executeUpdate(
                "INSERT INTO folder_members (folder_id, item_id, item_type, tenant_id, owner_id, added_at) "
                        + "SELECT f.id, elem->>'id', elem->>'type', f.tenant_id, f.owner_id, "
                        + "COALESCE(f.updated_at, NOW()) "
                        + "FROM folders f, LATERAL jsonb_array_elements(f.items::jsonb) AS elem "
                        + "WHERE f.items IS NOT NULL AND f.items != '[]' AND f.items != '' "
                        + "AND NOT EXISTS ("
                        + "SELECT 1 FROM folder_members fm "
                        + "WHERE fm.folder_id = f.id AND fm.item_id = elem->>'id'"
                        + ")");
        if (inserted > 0) {
            log.info("V71: backfilled {} folder_members rows from folders.items JSON", inserted);
        }
    }

    private void deduplicatePerOwner(Statement stmt) throws Exception {
        int deleted = stmt.executeUpdate(
                "DELETE FROM folder_members WHERE id IN ("
                        + "SELECT fm.id FROM folder_members fm "
                        + "WHERE EXISTS ("
                        + "SELECT 1 FROM folder_members fm2 "
                        + "WHERE fm2.tenant_id = fm.tenant_id "
                        + "AND fm2.owner_id = fm.owner_id "
                        + "AND fm2.item_type = fm.item_type "
                        + "AND fm2.item_id = fm.item_id "
                        + "AND fm2.added_at > fm.added_at"
                        + ")"
                        + ")");
        if (deleted > 0) {
            log.info("V71: deduplicated {} folder_members rows (kept newest per owner)", deleted);
        }

        deleted = stmt.executeUpdate(
                "DELETE FROM folder_members WHERE id IN ("
                        + "SELECT fm.id FROM folder_members fm "
                        + "WHERE EXISTS ("
                        + "SELECT 1 FROM folder_members fm2 "
                        + "WHERE fm2.tenant_id = fm.tenant_id "
                        + "AND fm2.owner_id = fm.owner_id "
                        + "AND fm2.item_type = fm.item_type "
                        + "AND fm2.item_id = fm.item_id "
                        + "AND fm2.id > fm.id "
                        + "AND fm2.added_at = fm.added_at"
                        + ")"
                        + ")");
        if (deleted > 0) {
            log.info("V71: deduplicated {} additional rows with same timestamp (kept highest id)", deleted);
        }
    }

    private void dropConstraintSafe(Statement stmt, boolean isPostgres,
                                     String table, String constraint) throws Exception {
        if (isPostgres) {
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT 1 FROM information_schema.table_constraints "
                            + "WHERE table_name = '" + table + "' "
                            + "AND constraint_name = '" + constraint + "'")) {
                if (rs.next()) {
                    stmt.execute("ALTER TABLE " + table + " DROP CONSTRAINT " + constraint);
                }
            }
        } else {
            try {
                stmt.execute("ALTER TABLE " + table + " DROP CONSTRAINT " + constraint);
            } catch (Exception e) {
                log.debug("V71: constraint {} not found on {}, skipping drop", constraint, table);
            }
        }
    }
}
