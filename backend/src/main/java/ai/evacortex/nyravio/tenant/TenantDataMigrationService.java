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
import java.util.Set;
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
 * deployment. Discovers tenant-scoped tables, resolves FK dependencies via
 * topological sort, and copies rows matching the given tenant ID.
 *
 * <p>Tables referenced by tenant-scoped FKs but lacking a {@code tenant_id}
 * column (lookup/reference tables) are copied in full before tenant data.
 *
 * <p>Idempotent: uses {@code INSERT ... ON CONFLICT DO NOTHING} so re-running
 * is safe. The {@code tenants} table is excluded — the tenant's own row is
 * seeded during provisioning. After copy, row counts are verified for
 * integrity. Sequence values are synchronized from the source database.
 *
 * <p>This is an offline migration tool — the tenant should not be ACTIVE
 * during migration. Caller is responsible for status transitions.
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
     * <p>Steps:
     * <ol>
     *   <li>Discover tenant-scoped tables (have {@code tenant_id} column)</li>
     *   <li>Discover dependent lookup tables (FK targets without {@code tenant_id})</li>
     *   <li>Topological sort for FK-safe insertion order</li>
     *   <li>Copy lookup tables in full, tenant tables filtered by tenant_id</li>
     *   <li>Synchronize sequence values</li>
     *   <li>Verify row counts match</li>
     * </ol>
     *
     * @return summary including per-table results and verification status
     */
    public MigrationResult migrate(String tenantId, String dbUrl,
                                   String dbUsername, String dbPasswordRef) {
        String password = (dbPasswordRef != null && !dbPasswordRef.isBlank())
                ? secretService.resolve(dbPasswordRef) : null;

        Set<String> tenantTables = discoverTenantScopedTables();
        Set<String> lookupTables = discoverLookupDependencies(tenantTables);
        List<String> orderedTables = topologicalSort(tenantTables, lookupTables);

        log.info("Migration plan for '{}': {} tenant tables, {} lookup tables, {} total ordered",
                tenantId, tenantTables.size(), lookupTables.size(), orderedTables.size());

        List<TableMigrationResult> results = new ArrayList<>();
        int totalRows = 0;
        int failedTables = 0;

        try (Connection dstConn = DriverManager.getConnection(dbUrl, dbUsername, password)) {
            dstConn.setAutoCommit(false);

            for (String table : orderedTables) {
                try {
                    boolean isTenantScoped = tenantTables.contains(table);
                    int rows = migrateTable(tenantId, table, isTenantScoped, dstConn);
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
                syncSequences(dstConn);
                dstConn.commit();
                log.info("Migration committed for tenant '{}'", tenantId);
            } else {
                dstConn.rollback();
                log.warn("Migration rolled back for tenant '{}' due to {} table failures",
                        tenantId, failedTables);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Migration connection failed for tenant '" + tenantId + "': "
                            + e.getMessage(), e);
        }

        // Verify integrity after commit
        boolean verified = false;
        if (failedTables == 0) {
            verified = verifyIntegrity(tenantId, tenantTables, dbUrl, dbUsername, password);
        }

        return new MigrationResult(tenantId, orderedTables.size(), totalRows,
                failedTables, verified, results);
    }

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

    /**
     * Finds tables that tenant-scoped tables reference via FK but that don't
     * have a tenant_id column themselves (lookup/reference data).
     */
    private Set<String> discoverLookupDependencies(Set<String> tenantTables) {
        String sql = """
                SELECT DISTINCT ccu.table_name AS referenced_table
                FROM information_schema.table_constraints tc
                JOIN information_schema.constraint_column_usage ccu
                  ON tc.constraint_name = ccu.constraint_name
                  AND tc.table_schema = ccu.table_schema
                WHERE tc.constraint_type = 'FOREIGN KEY'
                  AND tc.table_schema = 'public'
                  AND tc.table_name = ?
                """;
        Set<String> lookupTables = new LinkedHashSet<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (String table : tenantTables) {
                ps.setString(1, table);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String ref = rs.getString("referenced_table");
                        if (!tenantTables.contains(ref) && !EXCLUDED_TABLES.contains(ref)) {
                            lookupTables.add(ref);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to discover lookup dependencies: " + e.getMessage(), e);
        }
        return lookupTables;
    }

    /**
     * Topological sort: lookup tables first (no internal ordering needed),
     * then tenant tables ordered so that FK targets appear before sources.
     */
    private List<String> topologicalSort(Set<String> tenantTables, Set<String> lookupTables) {
        Map<String, Set<String>> deps = loadForeignKeyDeps(tenantTables);

        List<String> ordered = new ArrayList<>(lookupTables);

        // Kahn's algorithm on tenant tables
        Set<String> remaining = new HashSet<>(tenantTables);
        Map<String, Set<String>> inDeps = new HashMap<>();
        for (String table : remaining) {
            inDeps.put(table, new HashSet<>());
        }
        for (var entry : deps.entrySet()) {
            for (String dep : entry.getValue()) {
                if (remaining.contains(dep)) {
                    inDeps.computeIfAbsent(entry.getKey(), k -> new HashSet<>()).add(dep);
                }
            }
        }

        while (!remaining.isEmpty()) {
            String next = null;
            for (String table : remaining) {
                Set<String> tableDeps = inDeps.getOrDefault(table, Set.of());
                if (tableDeps.isEmpty() || ordered.containsAll(tableDeps)) {
                    next = table;
                    break;
                }
            }
            if (next == null) {
                // Cycle detected — add remaining in discovery order
                log.warn("FK cycle detected among tables: {}. Proceeding with deferred FK checks.",
                        remaining);
                ordered.addAll(remaining);
                break;
            }
            ordered.add(next);
            remaining.remove(next);
        }

        return ordered;
    }

    private Map<String, Set<String>> loadForeignKeyDeps(Set<String> tables) {
        String sql = """
                SELECT tc.table_name, ccu.table_name AS referenced_table
                FROM information_schema.table_constraints tc
                JOIN information_schema.constraint_column_usage ccu
                  ON tc.constraint_name = ccu.constraint_name
                  AND tc.table_schema = ccu.table_schema
                WHERE tc.constraint_type = 'FOREIGN KEY'
                  AND tc.table_schema = 'public'
                """;
        Map<String, Set<String>> deps = new HashMap<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String table = rs.getString("table_name");
                String ref = rs.getString("referenced_table");
                if (tables.contains(table) && !table.equals(ref)) {
                    deps.computeIfAbsent(table, k -> new HashSet<>()).add(ref);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to load FK dependencies: " + e.getMessage(), e);
        }
        return deps;
    }

    private int migrateTable(String tenantId, String table,
                             boolean filterByTenant, Connection dstConn) throws SQLException {
        List<String> columns = getColumnNames(table);
        if (columns.isEmpty()) {
            return 0;
        }

        String columnList = String.join(", ", columns);
        String selectSql = "SELECT " + columnList + " FROM " + table
                + (filterByTenant ? " WHERE tenant_id = ?" : "");
        String placeholders = String.join(", ",
                columns.stream().map(c -> "?").toList());
        String insertSql = "INSERT INTO " + table + " (" + columnList
                + ") VALUES (" + placeholders + ") ON CONFLICT DO NOTHING";

        int count = 0;
        try (Connection srcConn = controlPlaneDataSource.getConnection();
             PreparedStatement selectPs = srcConn.prepareStatement(selectSql);
             PreparedStatement insertPs = dstConn.prepareStatement(insertSql)) {
            if (filterByTenant) {
                selectPs.setString(1, tenantId);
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

    /**
     * Synchronizes sequence current values from the source database to the
     * destination. Prevents PK collisions when new rows are inserted in the
     * tenant database after migration.
     */
    private void syncSequences(Connection dstConn) throws SQLException {
        String discoverSql = """
                SELECT sequencename FROM pg_sequences
                WHERE schemaname = 'public'
                """;
        List<String> sequences = new ArrayList<>();
        try (Connection srcConn = controlPlaneDataSource.getConnection();
             Statement stmt = srcConn.createStatement();
             ResultSet rs = stmt.executeQuery(discoverSql)) {
            while (rs.next()) {
                sequences.add(rs.getString("sequencename"));
            }
        }

        for (String seq : sequences) {
            try (Connection srcConn = controlPlaneDataSource.getConnection();
                 Statement srcStmt = srcConn.createStatement();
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
                // pg_sequences may not exist on H2 — skip gracefully
                log.debug("Skipping sequence sync for '{}': {}", seq, e.getMessage());
            }
        }
    }

    /**
     * Verifies that row counts in the destination match the source for all
     * tenant-scoped tables. Returns false if any mismatch is found.
     */
    private boolean verifyIntegrity(String tenantId, Set<String> tenantTables,
                                    String dbUrl, String dbUsername, String dbPassword) {
        boolean allMatch = true;
        try (Connection srcConn = controlPlaneDataSource.getConnection();
             Connection dstConn = DriverManager.getConnection(dbUrl, dbUsername, dbPassword)) {
            for (String table : tenantTables) {
                long srcCount = countRows(srcConn, table, tenantId);
                long dstCount = countRows(dstConn, table, tenantId);
                if (srcCount != dstCount) {
                    log.error("Integrity mismatch for table '{}' tenant '{}': "
                                    + "source={}, destination={}",
                            table, tenantId, srcCount, dstCount);
                    allMatch = false;
                }
            }
        } catch (SQLException e) {
            log.error("Integrity verification failed for tenant '{}': {}",
                    tenantId, e.getMessage());
            return false;
        }
        if (allMatch) {
            log.info("Data integrity verified for tenant '{}'", tenantId);
        }
        return allMatch;
    }

    private long countRows(Connection conn, String table, String tenantId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + table + " WHERE tenant_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private List<String> getColumnNames(String table) throws SQLException {
        String sql = "SELECT * FROM " + table + " WHERE 1=0";
        List<String> columns = new ArrayList<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                columns.add(meta.getColumnName(i));
            }
        }
        return columns;
    }

    public record MigrationResult(
            String tenantId,
            int tablesProcessed,
            int totalRowsMigrated,
            int failedTables,
            boolean verified,
            List<TableMigrationResult> details) {
    }

    public record TableMigrationResult(String table, int rowsMigrated, String error) {
    }
}
