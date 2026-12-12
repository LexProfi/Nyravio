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
package ai.evacortex.nyravio.search;

import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import jakarta.persistence.EntityManager;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class KeywordSearchConfiguration {

    private static final Logger log = LoggerFactory.getLogger(KeywordSearchConfiguration.class);

    @Bean
    KeywordSearchStrategy keywordSearchStrategy(MetadataDataSourceProvider metadataDs,
                                                EntityManager entityManager) {
        if (isPostgresql(metadataDs.get())) {
            log.info("Keyword search: PostgreSQL full-text search (tsvector + GIN)");
            return new PostgresKeywordSearchStrategy(entityManager);
        }
        log.info("Keyword search: fallback (LIKE-based queries)");
        return new FallbackKeywordSearchStrategy(entityManager);
    }

    private static boolean isPostgresql(DataSource dataSource) {
        try (var conn = dataSource.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            return productName != null && productName.contains("PostgreSQL");
        } catch (Exception e) {
            log.warn("Could not detect database type, "
                    + "defaulting to fallback keyword search: {}", e.getMessage());
            return false;
        }
    }
}
