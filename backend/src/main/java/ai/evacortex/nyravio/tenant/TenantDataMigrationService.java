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
package ai.evacortex.nyravio.tenant;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Copies tenant-scoped rows from the control-plane (shared) database into
 * a tenant's dedicated database.
 *
 * <p>Used during the transition from single-database to database-per-tenant
 * deployment. Tables are classified into three categories via an explicit
 * ownership model:
 * <ol>
 *   <li><b>Tenant-scoped</b> — have a {@code tenant_id} column, filtered
 *       directly by {@code WHERE tenant_id = ?}.</li>
 *   <li><b>Dependent</b> — declared in {@link #DEPENDENT_TABLES}, have a
 *       foreign key to a tenant-scoped table but no {@code tenant_id}.
 *       Filtered by joining through the FK.</li>
 *   <li><b>Lookup</b> — declared in {@link #LOOKUP_TABLES}, contain shared
 *       reference data copied in full.</li>
 * </ol>
 *
 * <p>Data is read under a single {@code REPEATABLE READ} source connection
 * for a consistent snapshot. Idempotent via {@code INSERT ... ON CONFLICT
 * DO NOTHING}.
 *
 * <p>Verification after copy checks content identity (streaming row-by-row
 * comparison ordered by primary key) and FK integrity (orphaned references)
 * in the destination — <b>before</b> commit. A destination row with the
 * same PK but different content (e.g. from a prior partial run) causes
 * verification failure and rollback.
 */
@Service
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
public class TenantDataMigrationService {

    private static final Logger log = LoggerFactory.getLogger(TenantDataMigrationService.class);

    private static final Set<String> EXCLUDED_TABLES = Set.of(
            "tenants", "flyway_schema_history", "admin_settings");

    /**
     * Tables without {@code tenant_id} that belong to a tenant through a
     * foreign key to a tenant-scoped parent. Each entry maps the table name
     * to its FK relationship with the parent.
     *
     * <p>Current schema: only {@code group_members} (FK {@code group_id}
     * → {@code groups.id}, where {@code groups} has {@code tenant_id}).
     */
    static final Map<String, FkFilter> DEPENDENT_TABLES = Map.of(
            "group_members", new FkFilter("group_id", "groups", "id"));

    /**
     * Tables containing shared reference data with no tenant relationship.
     * Copied in full during migration.
     */
    static final Set<String> LOOKUP_TABLES = Set.of();

    private final DataSource controlPlaneDataSource;
    private final SecretResolutionService secretService;

    public TenantDataMigrationService(
            @Qualifier("controlPlaneDataSource") DataSource controlPlaneDataSource,
            SecretResolutionService secretService) {
        this.controlPlaneDataSource = controlPlaneDataSource;
        this.secretService = secretService;
    }

    /**
     * Verifies that the tenant's data in the target database is identical
     * to the control-plane source. Used by activation to confirm that
     * migration completed successfully for a specific tenant and DB.
     *
     * <p>Runs the same content identity check as {@link #migrate} but
     * against committed data — no copy, no mutation.
     *
     * @return true if all tenant-scoped data matches between source and target
     */
    public boolean verifyMigration(String tenantId, String dbUrl,
                                    String dbUsername, String dbPasswordRef) {
        String password = resolvePassword(dbPasswordRef);
        try (Connection srcConn = controlPlaneDataSource.getConnection()) {
            srcConn.setAutoCommit(false);
            srcConn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);

            Set<String> tenantTables = discoverTenantScopedTables(srcConn);
            List<FkRelationship> allFks = loadAllForeignKeys(srcConn);
            Map<String, FkFilter> effectiveDependentTables =
                    filterToExistingTables(srcConn, DEPENDENT_TABLES);
            Set<String> effectiveLookupTables =
                    filterToExistingTableSet(srcConn, LOOKUP_TABLES);

            Set<String> allMigrationTables = new LinkedHashSet<>();
            allMigrationTables.addAll(tenantTables);
            allMigrationTables.addAll(effectiveDependentTables.keySet());
            allMigrationTables.addAll(effectiveLookupTables);
            List<String> orderedTables = topologicalSort(allMigrationTables, allFks);

            try (Connection dstConn = DriverManager.getConnection(
                    dbUrl, dbUsername, password)) {
                boolean verified = verifyIntegrity(srcConn, dstConn, tenantId,
                        tenantTables, effectiveDependentTables,
                        effectiveLookupTables, allFks, orderedTables);
                srcConn.rollback();
                return verified;
            }
        } catch (SQLException e) {
            log.error("Migration verification failed for tenant '{}': {}",
                    tenantId, e.getMessage());
            return false;
        }
    }

    /**
     * Migrates all tenant-scoped data for the given tenant from the
     * control-plane database to the tenant's dedicated database.
     *
     * @return summary including per-table results and verification status
     */
    public MigrationResult migrate(String tenantId, String dbUrl,
                                   String dbUsername, String dbPasswordRef) {
        String password = resolvePassword(dbPasswordRef);

        List<TableMigrationResult> results = new ArrayList<>();
        int totalRows = 0;
        int failedTables = 0;
        boolean verified = false;
        List<String> orderedTables;

        try (Connection srcConn = controlPlaneDataSource.getConnection()) {
            srcConn.setAutoCommit(false);
            srcConn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);

            // Schema discovery on the snapshot connection
            Set<String> tenantTables = discoverTenantScopedTables(srcConn);
            List<FkRelationship> allFks = loadAllForeignKeys(srcConn);

            // Filter declared dependent/lookup tables to those present in source
            Map<String, FkFilter> effectiveDependentTables =
                    filterToExistingTables(srcConn, DEPENDENT_TABLES);
            Set<String> effectiveLookupTables =
                    filterToExistingTableSet(srcConn, LOOKUP_TABLES);

            Set<String> allMigrationTables = new LinkedHashSet<>();
            allMigrationTables.addAll(tenantTables);
            allMigrationTables.addAll(effectiveDependentTables.keySet());
            allMigrationTables.addAll(effectiveLookupTables);
            orderedTables = topologicalSort(allMigrationTables, allFks);

            log.info("Migration plan for '{}': {} tenant, {} dependent, "
                            + "{} lookup, {} total ordered",
                    tenantId, tenantTables.size(), effectiveDependentTables.size(),
                    effectiveLookupTables.size(), orderedTables.size());

            try (Connection dstConn = DriverManager.getConnection(
                    dbUrl, dbUsername, password)) {
                dstConn.setAutoCommit(false);

                for (String table : orderedTables) {
                    try {
                        int rows;
                        if (tenantTables.contains(table)) {
                            rows = migrateByTenantId(srcConn, dstConn, tenantId, table);
                        } else if (effectiveDependentTables.containsKey(table)) {
                            rows = migrateByFkFilter(srcConn, dstConn, tenantId,
                                    table, effectiveDependentTables.get(table));
                        } else {
                            rows = migrateLookupTable(srcConn, dstConn, table);
                        }
                        results.add(new TableMigrationResult(table, rows, null));
                        totalRows += rows;
                        if (rows > 0) {
                            log.info("Migrated {} rows from '{}' for tenant '{}'",
                                    rows, table, tenantId);
                        }
                    } catch (SQLException e) {
                        log.error("Failed to migrate table '{}' for tenant '{}': {}",
                                table, tenantId, e.getMessage());
                        results.add(new TableMigrationResult(table, 0, e.getMessage()));
                        failedTables++;
                    }
                }

                if (failedTables == 0) {
                    syncSequences(srcConn, dstConn);

                    verified = verifyIntegrity(srcConn, dstConn, tenantId,
                            tenantTables, effectiveDependentTables,
                            effectiveLookupTables, allFks, orderedTables);

                    if (verified) {
                        dstConn.commit();
                        log.info("Migration committed for tenant '{}'", tenantId);
                    } else {
                        log.warn("Integrity verification failed "
                                + "— rolling back migration for '{}'", tenantId);
                        dstConn.rollback();
                    }
                } else {
                    dstConn.rollback();
                    log.warn("Migration rolled back for tenant '{}' "
                                    + "due to {} table failures",
                            tenantId, failedTables);
                }
            }
            srcConn.rollback();
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Migration failed for tenant '" + tenantId + "': "
                            + e.getMessage(), e);
        }

        return new MigrationResult(tenantId,
                results.size(), totalRows, failedTables, verified, results);
    }

    // ── Schema discovery ─────────────────────────────────────────────────

    private Set<String> discoverTenantScopedTables(Connection conn) throws SQLException {
        String sql = """
                SELECT DISTINCT table_name FROM information_schema.columns
                WHERE column_name = 'tenant_id'
                  AND table_schema = 'public'
                ORDER BY table_name
                """;
        Set<String> tables = new LinkedHashSet<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String name = rs.getString("table_name");
                if (!EXCLUDED_TABLES.contains(name)) {
                    tables.add(name);
                }
            }
        }
        return tables;
    }

    private List<FkRelationship> loadAllForeignKeys(Connection conn) throws SQLException {
        String sql = """
                SELECT kcu.table_name  AS source_table,
                       kcu.column_name AS source_column,
                       ccu.table_name  AS target_table,
                       ccu.column_name AS target_column
                FROM information_schema.table_constraints tc
                JOIN information_schema.key_column_usage kcu
                  ON tc.constraint_name = kcu.constraint_name
                  AND tc.table_schema = kcu.table_schema
                JOIN information_schema.constraint_column_usage ccu
                  ON tc.constraint_name = ccu.constraint_name
                  AND tc.table_schema = ccu.table_schema
                WHERE tc.constraint_type = 'FOREIGN KEY'
                  AND tc.table_schema = 'public'
                """;
        List<FkRelationship> fks = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                fks.add(new FkRelationship(
                        rs.getString("source_table"),
                        rs.getString("source_column"),
                        rs.getString("target_table"),
                        rs.getString("target_column")));
            }
        }
        return fks;
    }

    /**
     * Filters declared dependent tables to those whose parent table exists
     * in the source schema. Tables added in future migrations may not yet
     * exist in the source database being migrated from.
     */
    private Map<String, FkFilter> filterToExistingTables(
            Connection conn, Map<String, FkFilter> declared) throws SQLException {
        Map<String, FkFilter> result = new HashMap<>();
        for (var entry : declared.entrySet()) {
            if (tableExists(conn, entry.getKey())) {
                result.put(entry.getKey(), entry.getValue());
            } else {
                log.debug("Skipping declared dependent table '{}' "
                        + "— not found in source schema", entry.getKey());
            }
        }
        return result;
    }

    private Set<String> filterToExistingTableSet(
            Connection conn, Set<String> declared) throws SQLException {
        Set<String> result = new LinkedHashSet<>();
        for (String table : declared) {
            if (tableExists(conn, table)) {
                result.add(table);
            }
        }
        return result;
    }

    private boolean tableExists(Connection conn, String table) throws SQLException {
        try (ResultSet rs = conn.getMetaData().getTables(
                null, "public", table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    // ── Topological sort ─────────────────────────────────────────────────

    private List<String> topologicalSort(Set<String> allTables,
                                         List<FkRelationship> allFks) {
        Map<String, Set<String>> deps = new HashMap<>();
        for (String table : allTables) {
            deps.put(table, new HashSet<>());
        }
        for (FkRelationship fk : allFks) {
            if (allTables.contains(fk.sourceTable())
                    && allTables.contains(fk.targetTable())
                    && !fk.sourceTable().equals(fk.targetTable())) {
                deps.get(fk.sourceTable()).add(fk.targetTable());
            }
        }

        // Kahn's algorithm
        List<String> ordered = new ArrayList<>();
        Set<String> remaining = new HashSet<>(allTables);

        while (!remaining.isEmpty()) {
            String next = null;
            for (String table : remaining) {
                Set<String> tableDeps = deps.getOrDefault(table, Set.of());
                if (tableDeps.isEmpty() || ordered.containsAll(tableDeps)) {
                    next = table;
                    break;
                }
            }
            if (next == null) {
                log.warn("FK cycle detected among tables: {}. "
                        + "Proceeding with deferred FK checks.", remaining);
                ordered.addAll(remaining);
                break;
            }
            ordered.add(next);
            remaining.remove(next);
        }

        return ordered;
    }

    // ── Data copy ────────────────────────────────────────────────────────

    private int migrateByTenantId(Connection srcConn, Connection dstConn,
                                   String tenantId, String table) throws SQLException {
        List<String> columns = getColumnNames(srcConn, table);
        if (columns.isEmpty()) return 0;

        String columnList = String.join(", ", columns);
        String selectSql = "SELECT " + columnList + " FROM " + table
                + " WHERE tenant_id = ?";
        return copyRows(srcConn, dstConn, table, columns, selectSql, tenantId);
    }

    private int migrateByFkFilter(Connection srcConn, Connection dstConn,
                                   String tenantId, String table,
                                   FkFilter filter) throws SQLException {
        List<String> columns = getColumnNames(srcConn, table);
        if (columns.isEmpty()) return 0;

        String qualifiedColumns = columns.stream()
                .map(c -> "t." + c)
                .collect(Collectors.joining(", "));
        String selectSql = "SELECT " + qualifiedColumns + " FROM " + table + " t"
                + " JOIN " + filter.parentTable() + " p"
                + " ON t." + filter.fkColumn() + " = p." + filter.parentPkColumn()
                + " WHERE p.tenant_id = ?";
        return copyRows(srcConn, dstConn, table, columns, selectSql, tenantId);
    }

    private int migrateLookupTable(Connection srcConn, Connection dstConn,
                                    String table) throws SQLException {
        List<String> columns = getColumnNames(srcConn, table);
        if (columns.isEmpty()) return 0;

        String columnList = String.join(", ", columns);
        String selectSql = "SELECT " + columnList + " FROM " + table;
        return copyRows(srcConn, dstConn, table, columns, selectSql, null);
    }

    private int copyRows(Connection srcConn, Connection dstConn, String table,
                          List<String> columns, String selectSql,
                          String paramValue) throws SQLException {
        String columnList = String.join(", ", columns);
        String placeholders = String.join(", ",
                columns.stream().map(c -> "?").toList());
        String insertSql = "INSERT INTO " + table + " (" + columnList
                + ") VALUES (" + placeholders + ") ON CONFLICT DO NOTHING";

        int count = 0;
        try (PreparedStatement selectPs = srcConn.prepareStatement(selectSql);
             PreparedStatement insertPs = dstConn.prepareStatement(insertSql)) {
            if (paramValue != null) {
                selectPs.setString(1, paramValue);
            }
            try (ResultSet rs = selectPs.executeQuery()) {
                int colCount = columns.size();
                while (rs.next()) {
                    for (int i = 1; i <= colCount; i++) {
                        insertPs.setObject(i, rs.getObject(i));
                    }
                    insertPs.addBatch();
                    count++;
                    if (count % 1000 == 0) {
                        insertPs.executeBatch();
                    }
                }
                if (count % 1000 != 0) {
                    insertPs.executeBatch();
                }
            }
        }
        return count;
    }

    // ── Sequence sync ────────────────────────────────────────────────────

    private void syncSequences(Connection srcConn, Connection dstConn) throws SQLException {
        String discoverSql = """
                SELECT sequencename FROM pg_sequences
                WHERE schemaname = 'public'
                """;
        List<String> sequences = new ArrayList<>();
        try (Statement stmt = srcConn.createStatement();
             ResultSet rs = stmt.executeQuery(discoverSql)) {
            while (rs.next()) {
                sequences.add(rs.getString("sequencename"));
            }
        } catch (SQLException e) {
            log.debug("Skipping sequence discovery (not PostgreSQL?): {}", e.getMessage());
            return;
        }

        for (String seq : sequences) {
            try (Statement srcStmt = srcConn.createStatement();
                 ResultSet rs = srcStmt.executeQuery(
                         "SELECT last_value, is_called FROM " + seq)) {
                if (rs.next()) {
                    long lastValue = rs.getLong("last_value");
                    boolean isCalled = rs.getBoolean("is_called");
                    if (isCalled && lastValue > 0) {
                        try (Statement dstStmt = dstConn.createStatement()) {
                            dstStmt.execute("SELECT setval('" + seq + "', "
                                    + lastValue + ", true)");
                        }
                        log.debug("Synchronized sequence '{}' to {}", seq, lastValue);
                    }
                }
            } catch (SQLException e) {
                log.debug("Skipping sequence sync for '{}': {}", seq, e.getMessage());
            }
        }
    }

    // ── Integrity verification ───────────────────────────────────────────

    /**
     * Verifies content identity and FK integrity on the destination
     * <b>before</b> commit. Uses the caller's connections so that
     * uncommitted destination data is visible within the same transaction.
     *
     * <p>Content identity: for each table, streams source and destination
     * rows ordered by primary key and compares every column value. Detects
     * rows with matching PK but differing content (which
     * {@code ON CONFLICT DO NOTHING} would silently skip).
     */
    private boolean verifyIntegrity(Connection srcConn, Connection dstConn,
                                    String tenantId, Set<String> tenantTables,
                                    Map<String, FkFilter> dependentTables,
                                    Set<String> lookupTables,
                                    List<FkRelationship> allFks,
                                    List<String> migratedTables) {
        boolean allOk = true;
        try {
            for (String table : tenantTables) {
                List<String> columns = getColumnNames(srcConn, table);
                String orderBy = buildOrderBy(srcConn, table, "");
                String cols = String.join(", ", columns);
                String sql = "SELECT " + cols + " FROM " + table
                        + " WHERE tenant_id = ?" + orderBy;
                if (!verifyContentIdentity(
                        srcConn, dstConn, table, columns, sql, tenantId)) {
                    allOk = false;
                }
            }

            // Reject destination containing data from other tenants
            for (String table : tenantTables) {
                long foreignRows = countForeignTenantRows(dstConn, table, tenantId);
                if (foreignRows > 0) {
                    log.error("Cross-tenant contamination in '{}': "
                            + "{} row(s) belonging to other tenants",
                            table, foreignRows);
                    allOk = false;
                }
            }

            for (var entry : dependentTables.entrySet()) {
                String table = entry.getKey();
                FkFilter filter = entry.getValue();
                List<String> columns = getColumnNames(srcConn, table);
                String orderBy = buildOrderBy(srcConn, table, "t.");
                String cols = columns.stream()
                        .map(c -> "t." + c)
                        .collect(Collectors.joining(", "));
                String sql = "SELECT " + cols + " FROM " + table + " t"
                        + " JOIN " + filter.parentTable() + " p"
                        + " ON t." + filter.fkColumn()
                        + " = p." + filter.parentPkColumn()
                        + " WHERE p.tenant_id = ?" + orderBy;
                if (!verifyContentIdentity(
                        srcConn, dstConn, table, columns, sql, tenantId)) {
                    allOk = false;
                }
            }

            for (String table : lookupTables) {
                List<String> columns = getColumnNames(srcConn, table);
                String orderBy = buildOrderBy(srcConn, table, "");
                String cols = String.join(", ", columns);
                String sql = "SELECT " + cols + " FROM " + table + orderBy;
                if (!verifyContentIdentity(
                        srcConn, dstConn, table, columns, sql, null)) {
                    allOk = false;
                }
            }

            // FK integrity — no orphaned references in destination
            Set<String> migratedSet = new HashSet<>(migratedTables);
            migratedSet.add("tenants"); // seeded during provisioning
            for (FkRelationship fk : allFks) {
                if (migratedSet.contains(fk.sourceTable())
                        && migratedSet.contains(fk.targetTable())) {
                    long orphans = countOrphanedReferences(dstConn, fk);
                    if (orphans > 0) {
                        log.error("FK integrity violation: {} orphan(s) in "
                                        + "'{}.{}' → '{}.{}'",
                                orphans, fk.sourceTable(), fk.sourceColumn(),
                                fk.targetTable(), fk.targetColumn());
                        allOk = false;
                    }
                }
            }
        } catch (SQLException e) {
            log.error("Integrity verification failed for tenant '{}': {}",
                    tenantId, e.getMessage());
            return false;
        }

        if (allOk) {
            log.info("Data integrity verified for tenant '{}'", tenantId);
        }
        return allOk;
    }

    /**
     * Streams source and destination result sets ordered by primary key,
     * comparing every column value. Returns false on the first mismatch
     * or row count difference.
     */
    private boolean verifyContentIdentity(Connection srcConn, Connection dstConn,
                                           String table, List<String> columns,
                                           String selectSql,
                                           String paramValue) throws SQLException {
        int colCount = columns.size();
        try (PreparedStatement srcPs = srcConn.prepareStatement(selectSql);
             PreparedStatement dstPs = dstConn.prepareStatement(selectSql)) {
            if (paramValue != null) {
                srcPs.setString(1, paramValue);
                dstPs.setString(1, paramValue);
            }
            try (ResultSet srcRs = srcPs.executeQuery();
                 ResultSet dstRs = dstPs.executeQuery()) {
                int row = 0;
                while (srcRs.next()) {
                    row++;
                    if (!dstRs.next()) {
                        log.error("Content mismatch in '{}': destination has "
                                + "fewer rows (stopped at row {})", table, row);
                        return false;
                    }
                    for (int i = 1; i <= colCount; i++) {
                        Object srcVal = srcRs.getObject(i);
                        Object dstVal = dstRs.getObject(i);
                        if (!Objects.equals(srcVal, dstVal)) {
                            log.error("Content mismatch in '{}' row {}, "
                                            + "column '{}'",
                                    table, row, columns.get(i - 1));
                            return false;
                        }
                    }
                }
                if (dstRs.next()) {
                    log.error("Content mismatch in '{}': destination has "
                            + "extra rows beyond source count {}", table, row);
                    return false;
                }
                return true;
            }
        }
    }

    private long countForeignTenantRows(Connection conn, String table,
                                         String tenantId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + table
                + " WHERE tenant_id <> ? OR tenant_id IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private long countOrphanedReferences(Connection conn,
                                          FkRelationship fk) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + fk.sourceTable() + " c"
                + " LEFT JOIN " + fk.targetTable() + " p"
                + " ON c." + fk.sourceColumn() + " = p." + fk.targetColumn()
                + " WHERE c." + fk.sourceColumn() + " IS NOT NULL"
                + " AND p." + fk.targetColumn() + " IS NULL";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    // ── Utilities ────────────────────────────────────────────────────────

    private List<String> getColumnNames(Connection conn, String table)
            throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT * FROM " + table + " WHERE 1=0")) {
            ResultSetMetaData meta = rs.getMetaData();
            List<String> columns = new ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                columns.add(meta.getColumnName(i));
            }
            return columns;
        }
    }

    private List<String> getPrimaryKeyColumns(Connection conn, String table)
            throws SQLException {
        TreeMap<Integer, String> pkMap = new TreeMap<>();
        try (ResultSet rs = conn.getMetaData().getPrimaryKeys(
                null, "public", table)) {
            while (rs.next()) {
                pkMap.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
            }
        }
        return new ArrayList<>(pkMap.values());
    }

    /**
     * Builds an ORDER BY clause from the table's primary key columns.
     * Returns empty string if the table has no primary key.
     *
     * @param tablePrefix prefix for column qualification (e.g. "t." for
     *                    aliased tables, "" for unaliased)
     */
    private String buildOrderBy(Connection conn, String table,
                                String tablePrefix) throws SQLException {
        List<String> pkCols = getPrimaryKeyColumns(conn, table);
        if (pkCols.isEmpty()) {
            return "";
        }
        return " ORDER BY " + pkCols.stream()
                .map(c -> tablePrefix + c)
                .collect(Collectors.joining(", "));
    }

    private String resolvePassword(String dbPasswordRef) {
        return (dbPasswordRef != null && !dbPasswordRef.isBlank())
                ? secretService.resolve(dbPasswordRef) : null;
    }

    // ── Records ──────────────────────────────────────────────────────────

    record FkRelationship(String sourceTable, String sourceColumn,
                          String targetTable, String targetColumn) {}

    record FkFilter(String fkColumn, String parentTable,
                    String parentPkColumn) {}

    public record MigrationResult(
            String tenantId,
            int tablesProcessed,
            int totalRowsMigrated,
            int failedTables,
            boolean verified,
            List<TableMigrationResult> details) {
    }

    public record TableMigrationResult(String table, int rowsMigrated,
                                       String error) {
    }
}
