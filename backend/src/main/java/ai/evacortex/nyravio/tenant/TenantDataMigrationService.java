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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * deployment. Tables are classified into three categories:
 * <ol>
 *   <li><b>Tenant-scoped</b> — have a {@code tenant_id} column, filtered
 *       directly by {@code WHERE tenant_id = ?}.</li>
 *   <li><b>Dependent</b> — no {@code tenant_id}, but have a foreign key to
 *       a tenant-scoped table (e.g. {@code group_members → groups}).
 *       Filtered by joining through the FK:
 *       {@code JOIN parent ON fk = parent.pk WHERE parent.tenant_id = ?}.
 *       This prevents leaking other tenants' data.</li>
 *   <li><b>Lookup</b> — referenced by tenant-scoped tables but contain no
 *       tenant-specific data. Copied in full (shared reference data).</li>
 * </ol>
 *
 * <p>Data is read under a single {@code REPEATABLE READ} source connection
 * for a consistent snapshot. Idempotent via {@code INSERT ... ON CONFLICT
 * DO NOTHING}.
 *
 * <p>Verification after commit checks both row counts and FK integrity
 * (orphaned references) in the destination. The {@code tenants} table is
 * excluded — the tenant's own row is seeded during provisioning.
 *
 * <p>This is an offline migration tool — the tenant should not be ACTIVE
 * during migration. Caller is responsible for status transitions and must
 * not activate a tenant whose migration result reports {@code verified=false}.
 */
@Service
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
public class TenantDataMigrationService {

    private static final Logger log = LoggerFactory.getLogger(TenantDataMigrationService.class);

    private static final Set<String> EXCLUDED_TABLES = Set.of(
            "tenants", "flyway_schema_history");

    private final DataSource controlPlaneDataSource;
    private final SecretResolutionService secretService;

    public TenantDataMigrationService(
            @Qualifier("controlPlaneDataSource") DataSource controlPlaneDataSource,
            SecretResolutionService secretService) {
        this.controlPlaneDataSource = controlPlaneDataSource;
        this.secretService = secretService;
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

        // Phase 1: Schema discovery and validated classification
        Set<String> tenantTables = discoverTenantScopedTables();
        List<FkRelationship> allFks = loadAllForeignKeys();
        ClassifiedTables classified = classifyAndValidateTables(tenantTables, allFks);
        Map<String, FkFilter> dependentTables = classified.dependentTables();
        Set<String> lookupTables = classified.lookupTables();

        Set<String> allMigrationTables = new LinkedHashSet<>();
        allMigrationTables.addAll(tenantTables);
        allMigrationTables.addAll(dependentTables.keySet());
        allMigrationTables.addAll(lookupTables);
        List<String> orderedTables = topologicalSort(allMigrationTables, allFks);

        log.info("Migration plan for '{}': {} tenant, {} dependent, {} lookup, {} total ordered",
                tenantId, tenantTables.size(), dependentTables.size(),
                lookupTables.size(), orderedTables.size());

        // Phase 2: Data copy under REPEATABLE READ snapshot
        List<TableMigrationResult> results = new ArrayList<>();
        int totalRows = 0;
        int failedTables = 0;
        boolean verified = false;

        try (Connection srcConn = controlPlaneDataSource.getConnection()) {
            srcConn.setAutoCommit(false);
            srcConn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);

            try (Connection dstConn = DriverManager.getConnection(dbUrl, dbUsername, password)) {
                dstConn.setAutoCommit(false);

                for (String table : orderedTables) {
                    try {
                        int rows;
                        if (tenantTables.contains(table)) {
                            rows = migrateByTenantId(srcConn, dstConn, tenantId, table);
                        } else if (dependentTables.containsKey(table)) {
                            rows = migrateByFkFilter(srcConn, dstConn, tenantId,
                                    table, dependentTables.get(table));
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

                    // Verify integrity BEFORE commit — rollback if checks fail
                    verified = verifyIntegrity(srcConn, dstConn, tenantId,
                            tenantTables, dependentTables, allFks, orderedTables);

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
                    log.warn("Migration rolled back for tenant '{}' due to {} table failures",
                            tenantId, failedTables);
                }
            }
            // Release the REPEATABLE READ snapshot
            srcConn.rollback();
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Migration failed for tenant '" + tenantId + "': "
                            + e.getMessage(), e);
        }

        return new MigrationResult(tenantId, orderedTables.size(), totalRows,
                failedTables, verified, results);
    }

    // ── Schema discovery ─────────────────────────────────────────────────

    private Set<String> discoverTenantScopedTables() {
        String sql = """
                SELECT DISTINCT table_name FROM information_schema.columns
                WHERE column_name = 'tenant_id'
                  AND table_schema = 'public'
                ORDER BY table_name
                """;
        Set<String> tables = new LinkedHashSet<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String name = rs.getString("table_name");
                if (!EXCLUDED_TABLES.contains(name)) {
                    tables.add(name);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to discover tenant-scoped tables: " + e.getMessage(), e);
        }
        return tables;
    }

    private List<FkRelationship> loadAllForeignKeys() {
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
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                fks.add(new FkRelationship(
                        rs.getString("source_table"),
                        rs.getString("source_column"),
                        rs.getString("target_table"),
                        rs.getString("target_column")));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to load FK metadata: " + e.getMessage(), e);
        }
        return fks;
    }

    /**
     * Discovers all base tables in the public schema.
     */
    private Set<String> discoverAllPublicTables() {
        String sql = """
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                ORDER BY table_name
                """;
        Set<String> tables = new LinkedHashSet<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                tables.add(rs.getString("table_name"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to discover public tables: " + e.getMessage(), e);
        }
        return tables;
    }

    /**
     * Classifies tables into tenant-scoped, dependent, and lookup based
     * on schema structure, then validates the classification.
     *
     * <p>Unlike a pure FK heuristic, this method validates:
     * <ul>
     *   <li>Every dependent table's FK target is a tenant-scoped table
     *       with a {@code tenant_id} column (filterable join path).</li>
     *   <li>Every public table is either classified or excluded — tables
     *       with FK relationships to classified tables that are themselves
     *       unclassified cause an immediate failure.</li>
     * </ul>
     */
    private ClassifiedTables classifyAndValidateTables(
            Set<String> tenantTables, List<FkRelationship> allFks) {

        Set<String> allPublicTables = discoverAllPublicTables();

        Map<String, FkFilter> dependentTables = new LinkedHashMap<>();
        Set<String> referencedByTenantOrDependent = new LinkedHashSet<>();

        for (FkRelationship fk : allFks) {
            String src = fk.sourceTable();
            String tgt = fk.targetTable();

            if (!tenantTables.contains(src) && tenantTables.contains(tgt)
                    && !EXCLUDED_TABLES.contains(src)) {
                dependentTables.putIfAbsent(src,
                        new FkFilter(fk.sourceColumn(), tgt, fk.targetColumn()));
            }

            if (tenantTables.contains(src) && !tenantTables.contains(tgt)
                    && !EXCLUDED_TABLES.contains(tgt)) {
                referencedByTenantOrDependent.add(tgt);
            }
        }

        for (FkRelationship fk : allFks) {
            if (dependentTables.containsKey(fk.sourceTable())
                    && !tenantTables.contains(fk.targetTable())
                    && !dependentTables.containsKey(fk.targetTable())
                    && !EXCLUDED_TABLES.contains(fk.targetTable())) {
                referencedByTenantOrDependent.add(fk.targetTable());
            }
        }

        Set<String> lookupTables = new LinkedHashSet<>();
        for (String table : referencedByTenantOrDependent) {
            if (!dependentTables.containsKey(table) && !tenantTables.contains(table)) {
                lookupTables.add(table);
            }
        }

        // Validate: each dependent table FK must target a tenant-scoped table
        for (var entry : dependentTables.entrySet()) {
            FkFilter filter = entry.getValue();
            if (!tenantTables.contains(filter.parentTable())) {
                throw new IllegalStateException(
                        "Dependent table '" + entry.getKey()
                                + "' FK target '" + filter.parentTable()
                                + "' is not tenant-scoped (no tenant_id column)");
            }
        }

        // Validate completeness: tables with FK relationships to the
        // migration scope must be classified — silent omission risks
        // data loss or orphaned references.
        Set<String> classified = new HashSet<>(tenantTables);
        classified.addAll(dependentTables.keySet());
        classified.addAll(lookupTables);
        classified.addAll(EXCLUDED_TABLES);

        Set<String> unclassified = new LinkedHashSet<>(allPublicTables);
        unclassified.removeAll(classified);

        if (!unclassified.isEmpty()) {
            Set<String> related = new LinkedHashSet<>();
            for (FkRelationship fk : allFks) {
                if ((unclassified.contains(fk.sourceTable())
                        && classified.contains(fk.targetTable()))
                        || (unclassified.contains(fk.targetTable())
                        && classified.contains(fk.sourceTable()))) {
                    related.add(unclassified.contains(fk.sourceTable())
                            ? fk.sourceTable() : fk.targetTable());
                }
            }
            if (!related.isEmpty()) {
                throw new IllegalStateException(
                        "Tables with FK relationships to migration scope are "
                                + "unclassified: " + related
                                + ". Add tenant_id column, FK relationship, "
                                + "or add to EXCLUDED_TABLES.");
            }
            log.info("Tables outside migration scope (no tenant data relationship): {}",
                    unclassified);
        }

        return new ClassifiedTables(dependentTables, lookupTables);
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
     * Verifies row counts and FK integrity on the destination connection
     * <b>before</b> commit. Uses the caller's connections so that
     * uncommitted destination data is visible within the same transaction.
     */
    private boolean verifyIntegrity(Connection srcConn, Connection dstConn,
                                    String tenantId, Set<String> tenantTables,
                                    Map<String, FkFilter> dependentTables,
                                    List<FkRelationship> allFks,
                                    List<String> migratedTables) {
        boolean allOk = true;
        try {
            // Row count match for tenant-scoped tables
            for (String table : tenantTables) {
                long srcCount = countRowsByTenantId(srcConn, table, tenantId);
                long dstCount = countRowsByTenantId(dstConn, table, tenantId);
                if (srcCount != dstCount) {
                    log.error("Row count mismatch: table='{}', source={}, destination={}",
                            table, srcCount, dstCount);
                    allOk = false;
                }
            }

            // Row count match for dependent tables (FK-filtered source vs total dest)
            for (var entry : dependentTables.entrySet()) {
                String table = entry.getKey();
                FkFilter filter = entry.getValue();
                long srcCount = countRowsByFkFilter(srcConn, tenantId, table, filter);
                long dstCount = countAllRows(dstConn, table);
                if (srcCount != dstCount) {
                    log.error("Row count mismatch: dependent table='{}', "
                                    + "source(filtered)={}, destination={}",
                            table, srcCount, dstCount);
                    allOk = false;
                }
            }

            // FK integrity in destination — no orphaned references
            Set<String> migratedSet = new HashSet<>(migratedTables);
            migratedSet.add("tenants"); // seeded separately during provisioning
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

    private long countRowsByTenantId(Connection conn, String table,
                                      String tenantId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM " + table + " WHERE tenant_id = ?")) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private long countRowsByFkFilter(Connection conn, String tenantId,
                                      String table, FkFilter filter) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + table + " t"
                + " JOIN " + filter.parentTable() + " p"
                + " ON t." + filter.fkColumn() + " = p." + filter.parentPkColumn()
                + " WHERE p.tenant_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private long countAllRows(Connection conn, String table) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getLong(1) : 0;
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

    private String resolvePassword(String dbPasswordRef) {
        return (dbPasswordRef != null && !dbPasswordRef.isBlank())
                ? secretService.resolve(dbPasswordRef) : null;
    }

    // ── Records ──────────────────────────────────────────────────────────

    record FkRelationship(String sourceTable, String sourceColumn,
                          String targetTable, String targetColumn) {}

    record FkFilter(String fkColumn, String parentTable,
                    String parentPkColumn) {}

    private record ClassifiedTables(
            Map<String, FkFilter> dependentTables,
            Set<String> lookupTables) {}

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
