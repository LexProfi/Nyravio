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
package ai.evacortex.nyravio.config;

import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantAwareTransactionManager;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * JPA persistence split for multi-tenant mode.
 *
 * <p>Two distinct persistence units:
 * <ul>
 *   <li><b>controlPlane</b> — fixed {@code controlPlaneDataSource}, manages
 *       only {@link Tenant} entity, used by {@link TenantRepository}. Accessible
 *       without ambient {@code TenantContext}.</li>
 *   <li><b>tenant</b> (primary) — routing DataSource resolved via
 *       {@code TenantContext}. Manages all other domain entities. Access without
 *       {@code TenantContext} fails at the DataSource level.</li>
 * </ul>
 *
 * <p>The Hibernate dialect is detected from the control-plane DataSource at
 * startup and applied explicitly to both EMFs. This avoids the tenant EMF
 * attempting a JDBC metadata probe against the routing DataSource (which
 * requires TenantContext and is unavailable at initialization time).
 *
 * <p>In single-tenant mode this configuration is inactive; Spring Boot
 * auto-configuration provides a single DataSource, EMF and transaction
 * manager for all repositories.
 */
@Configuration
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
class MultiTenantPersistenceConfig {

    // ── Tenant (primary) persistence ───────────────────────────────────

    @Configuration
    @ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
    @EnableJpaRepositories(
            basePackages = "ai.evacortex.nyravio",
            excludeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE,
                    classes = TenantRepository.class
            ),
            entityManagerFactoryRef = "entityManagerFactory",
            transactionManagerRef = "transactionManager"
    )
    static class TenantRepositoryScan {
    }

    // ── Control-plane persistence ──────────────────────────────────────

    @Configuration
    @ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "false")
    @EnableJpaRepositories(
            basePackageClasses = TenantRepository.class,
            entityManagerFactoryRef = "controlPlaneEntityManagerFactory",
            transactionManagerRef = "controlPlaneTransactionManager"
    )
    static class ControlPlaneRepositoryScan {
    }

    @Bean
    @Primary
    LocalContainerEntityManagerFactoryBean entityManagerFactory(
            EntityManagerFactoryBuilder builder,
            DataSource dataSource,
            @Qualifier("controlPlaneDataSource") DataSource controlPlane) {
        return builder
                .dataSource(dataSource)
                .packages("ai.evacortex.nyravio")
                .persistenceUnit("tenant")
                .properties(Map.of(
                        "hibernate.hbm2ddl.auto", "none",
                        "hibernate.dialect", detectDialect(controlPlane)))
                .build();
    }

    @Bean
    @Primary
    PlatformTransactionManager transactionManager(
            @Qualifier("entityManagerFactory") EntityManagerFactory emf) {
        return new TenantAwareTransactionManager(new JpaTransactionManager(emf));
    }

    @Bean
    LocalContainerEntityManagerFactoryBean controlPlaneEntityManagerFactory(
            EntityManagerFactoryBuilder builder,
            @Qualifier("controlPlaneDataSource") DataSource controlPlane) {
        return builder
                .dataSource(controlPlane)
                .packages(Tenant.class)
                .persistenceUnit("controlPlane")
                .properties(Map.of("hibernate.hbm2ddl.auto", "none"))
                .build();
    }

    @Bean
    PlatformTransactionManager controlPlaneTransactionManager(
            @Qualifier("controlPlaneEntityManagerFactory") EntityManagerFactory emf) {
        return new JpaTransactionManager(emf);
    }

    /**
     * Detects the Hibernate dialect class from the control-plane database
     * product name. Both tenant and control-plane databases use the same
     * database product, so a single probe is sufficient.
     */
    private static String detectDialect(DataSource controlPlane) {
        try (Connection conn = controlPlane.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            return switch (productName) {
                case "PostgreSQL" -> "org.hibernate.dialect.PostgreSQLDialect";
                case "H2" -> "org.hibernate.dialect.H2Dialect";
                default -> throw new IllegalStateException(
                        "Unsupported database product for multi-tenant mode: " + productName);
            };
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot determine database dialect from control-plane DataSource", e);
        }
    }
}
