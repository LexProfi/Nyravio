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
package ai.evacortex.nyravio;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for PostgreSQL integration tests. Supports two modes:
 * <ul>
 *   <li>CI: reads connection from NYRAVIO_TEST_DB_* env vars (external PostgreSQL)</li>
 *   <li>Local: starts Testcontainers with pgvector/pgvector:pg16</li>
 * </ul>
 */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
public abstract class PostgresIntegrationTestBase {

    private static final PostgreSQLContainer<?> LOCAL_POSTGRES;

    static {
        String envUrl = System.getenv("NYRAVIO_TEST_DB_URL");
        if (envUrl == null || envUrl.isBlank()) {
            LOCAL_POSTGRES = new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
                            .asCompatibleSubstituteFor("postgres"));
            LOCAL_POSTGRES.start();
            initPgVector(LOCAL_POSTGRES);
        } else {
            LOCAL_POSTGRES = null;
        }
    }

    /** Install pgvector via JDBC to avoid Testcontainers withInitScript classpath issue. */
    private static void initPgVector(PostgreSQLContainer<?> container) {
        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(
                     container.getJdbcUrl(), container.getUsername(), container.getPassword());
             java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE EXTENSION IF NOT EXISTS vector");
        } catch (java.sql.SQLException e) {
            throw new RuntimeException("Failed to initialize pgvector extension", e);
        }
    }

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        String envUrl = System.getenv("NYRAVIO_TEST_DB_URL");
        if (envUrl != null && !envUrl.isBlank()) {
            registry.add("spring.datasource.url", () -> envUrl);
            registry.add("spring.datasource.username",
                    () -> System.getenv("NYRAVIO_TEST_DB_USERNAME"));
            registry.add("spring.datasource.password",
                    () -> System.getenv("NYRAVIO_TEST_DB_PASSWORD"));
        } else if (LOCAL_POSTGRES != null) {
            registry.add("spring.datasource.url", LOCAL_POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", LOCAL_POSTGRES::getUsername);
            registry.add("spring.datasource.password", LOCAL_POSTGRES::getPassword);
        }
    }
}
