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
 * Repair migration for V71's constraint ordering issue. V71 ran the JSON
 * backfill while the old UNIQUE constraint (uq_folder_member_cross_folder)
 * was still active, which could fail on databases with multi-owner items.
 *
 * <p>This migration checks the actual state and repairs if needed:
 * <ul>
 *   <li>If the new constraint (uq_folder_member_per_owner) exists, V71
 *       completed successfully — this migration is a no-op.</li>
 *   <li>If the old constraint still exists, V71 failed partway through.
 *       Drop the old constraint first, then repeat backfill/dedup/add.</li>
 * </ul>
 */
public class V75__Folder_member_constraint_repair extends BaseJavaMigration {

    private static final Logger log =
            LoggerFactory.getLogger(V75__Folder_member_constraint_repair.class);

    @Override
    public void migrate(Context context) throws Exception {
        String productName = context.getConnection().getMetaData()
                .getDatabaseProductName();
        boolean isPostgres = productName.contains("PostgreSQL");

        if (!isPostgres) {
            log.info("V75: H2 detected — constraint repair not applicable, skipping");
            return;
        }

        try (Statement stmt = context.getConnection().createStatement()) {
            // Check if V71 fully succeeded
            if (constraintExists(stmt, "folder_members", "uq_folder_member_per_owner")) {
                log.info("V75: uq_folder_member_per_owner already exists — V71 completed, no-op");
                return;
            }

            log.info("V75: uq_folder_member_per_owner missing — repairing V71 constraint ordering");

            // Step 1: Drop the old constraint if it still exists (this was the
            // root cause — V71 tried to backfill before dropping it)
            if (constraintExists(stmt, "folder_members", "uq_folder_member_cross_folder")) {
                stmt.execute("ALTER TABLE folder_members DROP CONSTRAINT uq_folder_member_cross_folder");
                log.info("V75: dropped stale uq_folder_member_cross_folder constraint");
            }

            // Step 2: Ensure owner_id column exists (V71 may have added it)
            boolean ownerIdExists;
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT 1 FROM information_schema.columns "
                            + "WHERE table_name = 'folder_members' AND column_name = 'owner_id'")) {
                ownerIdExists = rs.next();
            }

            if (!ownerIdExists) {
                stmt.execute("ALTER TABLE folder_members ADD COLUMN owner_id VARCHAR(255)");
                stmt.execute(
                        "UPDATE folder_members SET owner_id = ("
                                + "SELECT f.owner_id FROM folders f WHERE f.id = folder_members.folder_id"
                                + ")");
                stmt.execute("DELETE FROM folder_members WHERE owner_id IS NULL");
                stmt.execute("ALTER TABLE folder_members ALTER COLUMN owner_id SET NOT NULL");
            }

            // Step 3: Backfill from JSON (safe now that old constraint is dropped)
            int inserted = stmt.executeUpdate(
                    "INSERT INTO folder_members (folder_id, item_id, item_type, tenant_id, owner_id, added_at) "
                            + "SELECT f.id, elem->>'id', elem->>'type', f.tenant_id, f.owner_id, "
                            + "COALESCE(f.updated_at, NOW()) "
                            + "FROM folders f, LATERAL jsonb_array_elements(f.items::jsonb) AS elem "
                            + "WHERE f.items IS NOT NULL AND f.items != '[]' AND f.items != '' "
                            + "AND NOT EXISTS ("
                            + "SELECT 1 FROM folder_members fm "
                            + "WHERE fm.folder_id = f.id AND fm.item_id = elem->>'id' "
                            + "AND fm.owner_id = f.owner_id"
                            + ")");
            if (inserted > 0) {
                log.info("V75: backfilled {} folder_members rows from folders.items JSON", inserted);
            }

            // Step 4: Deduplicate per owner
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
                log.info("V75: deduplicated {} folder_members rows (kept newest per owner)", deleted);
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
                log.info("V75: deduplicated {} additional rows with same timestamp", deleted);
            }

            // Step 5: Add the new constraint
            stmt.execute(
                    "ALTER TABLE folder_members ADD CONSTRAINT uq_folder_member_per_owner "
                            + "UNIQUE (tenant_id, owner_id, item_type, item_id)");

            // Step 6: Ensure owner index exists
            if (!indexExists(stmt, "idx_folder_member_owner")) {
                stmt.execute(
                        "CREATE INDEX idx_folder_member_owner ON folder_members (tenant_id, owner_id)");
            }

            log.info("V75: folder_members constraint repair completed successfully");
        }
    }

    private boolean constraintExists(Statement stmt, String table, String constraint) throws Exception {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT 1 FROM information_schema.table_constraints "
                        + "WHERE table_name = '" + table + "' "
                        + "AND constraint_name = '" + constraint + "'")) {
            return rs.next();
        }
    }

    private boolean indexExists(Statement stmt, String indexName) throws Exception {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT 1 FROM pg_indexes WHERE indexname = '" + indexName + "'")) {
            return rs.next();
        }
    }
}
