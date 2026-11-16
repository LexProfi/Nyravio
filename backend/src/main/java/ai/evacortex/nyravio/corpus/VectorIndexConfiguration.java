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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;

/**
 * Selects the appropriate {@link VectorIndex} implementation based on
 * the active database type.
 *
 * <p>PostgreSQL → {@link PgvectorVectorIndex} (native pgvector SQL).
 * <br>H2 or other → {@link EmbeddedVectorIndex} (JVector in-process ANN).
 *
 * <p>Detection uses JDBC metadata, consistent with the V34 migration.
 */
@Configuration
class VectorIndexConfiguration {

    private static final Logger log = LoggerFactory.getLogger(VectorIndexConfiguration.class);

    @Bean
    VectorIndex vectorIndex(DataSource dataSource,
                            DocumentChunkRepository documentChunkRepository,
                            EmbeddingProperties embeddingProperties) {
        if (isPgvectorAvailable(dataSource)) {
            log.info("Vector index: pgvector (PostgreSQL native)");
            return new PgvectorVectorIndex(documentChunkRepository);
        }
        log.info("Vector index: embedded (JVector in-process ANN, {} dimensions)",
                embeddingProperties.dimensions());
        return new EmbeddedVectorIndex(documentChunkRepository,
                embeddingProperties.dimensions());
    }

    @EventListener(ApplicationReadyEvent.class)
    void initializeEmbeddedIndex(ApplicationReadyEvent event) {
        VectorIndex index = event.getApplicationContext().getBean(VectorIndex.class);
        if (index instanceof EmbeddedVectorIndex embedded) {
            embedded.initialize();
        }
    }

    @EventListener(ContextClosedEvent.class)
    void shutdownEmbeddedIndex(ContextClosedEvent event) {
        VectorIndex index = event.getApplicationContext().getBean(VectorIndex.class);
        if (index instanceof EmbeddedVectorIndex embedded) {
            embedded.shutdown();
        }
    }

    private static boolean isPgvectorAvailable(DataSource dataSource) {
        try (var conn = dataSource.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            if (productName == null || !productName.contains("PostgreSQL")) {
                return false;
            }
            try (var rs = conn.createStatement().executeQuery(
                    "SELECT 1 FROM pg_extension WHERE extname = 'vector'")) {
                return rs.next();
            }
        } catch (Exception e) {
            log.warn("Could not detect pgvector availability, "
                    + "defaulting to embedded vector index: {}", e.getMessage());
            return false;
        }
    }
}
