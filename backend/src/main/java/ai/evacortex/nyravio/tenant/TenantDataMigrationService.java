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
import java.util.List;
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
 * deployment. Discovers tenant-scoped tables by looking for a {@code tenant_id}
 * column in {@code information_schema.columns}, then copies rows matching the
 * given tenant ID.
 *
 * <p>Idempotent: uses {@code INSERT ... ON CONFLICT DO NOTHING} so re-running
 * is safe. The {@code tenants} table is excluded — the tenant's own row is
 * seeded during provisioning.
 */
@Service
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
public class TenantDataMigrationService {

    private static final Logger log = LoggerFactory.getLogger(TenantDataMigrationService.class);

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
     * @return summary of tables and row counts migrated
     */
    public MigrationResult migrate(String tenantId, String dbUrl,
                                   String dbUsername, String dbPasswordRef) {
        String password = (dbPasswordRef != null && !dbPasswordRef.isBlank())
                ? secretService.resolve(dbPasswordRef) : null;

        List<String> tables = discoverTenantScopedTables();
        log.info("Discovered {} tenant-scoped tables for migration of '{}'",
                tables.size(), tenantId);

        List<TableMigrationResult> results = new ArrayList<>();
        int totalRows = 0;
        int failedTables = 0;

        for (String table : tables) {
            try {
                int rows = migrateTable(tenantId, table, dbUrl, dbUsername, password);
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

        return new MigrationResult(tenantId, tables.size(), totalRows,
                failedTables, results);
    }

    private List<String> discoverTenantScopedTables() {
        String sql = """
                SELECT DISTINCT table_name FROM information_schema.columns
                WHERE column_name = 'tenant_id'
                  AND table_schema = 'public'
                  AND table_name <> 'tenants'
                ORDER BY table_name
                """;
        List<String> tables = new ArrayList<>();
        try (Connection conn = controlPlaneDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                tables.add(rs.getString("table_name"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to discover tenant-scoped tables: " + e.getMessage(), e);
        }
        return tables;
    }

    private int migrateTable(String tenantId, String table,
                             String dbUrl, String dbUsername,
                             String dbPassword) throws SQLException {
        // Read column names from the source
        List<String> columns = getColumnNames(table);
        if (columns.isEmpty()) {
            return 0;
        }

        String columnList = String.join(", ", columns);
        String selectSql = "SELECT " + columnList + " FROM " + table
                + " WHERE tenant_id = ?";
        String placeholders = String.join(", ",
                columns.stream().map(c -> "?").toList());
        String insertSql = "INSERT INTO " + table + " (" + columnList
                + ") VALUES (" + placeholders + ") ON CONFLICT DO NOTHING";

        int count = 0;
        try (Connection srcConn = controlPlaneDataSource.getConnection();
             PreparedStatement selectPs = srcConn.prepareStatement(selectSql);
             Connection dstConn = DriverManager.getConnection(
                     dbUrl, dbUsername, dbPassword)) {
            dstConn.setAutoCommit(false);
            selectPs.setString(1, tenantId);
            try (ResultSet rs = selectPs.executeQuery();
                 PreparedStatement insertPs = dstConn.prepareStatement(insertSql)) {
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
                dstConn.commit();
            } catch (SQLException e) {
                dstConn.rollback();
                throw e;
            }
        }
        return count;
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
            int tablesDiscovered,
            int totalRowsMigrated,
            int failedTables,
            List<TableMigrationResult> details) {
    }

    public record TableMigrationResult(String table, int rowsMigrated, String error) {
    }
}
