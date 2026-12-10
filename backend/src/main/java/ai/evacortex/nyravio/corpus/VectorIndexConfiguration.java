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

import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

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

    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    private volatile VectorIndex vectorIndexRef;

    VectorIndexConfiguration(TenantProperties tenantProperties,
                             TenantRepository tenantRepository) {
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @Bean
    VectorIndex vectorIndex(MetadataDataSourceProvider metadataDs,
                            DocumentChunkRepository documentChunkRepository,
                            EmbeddingProperties embeddingProperties) {
        DataSource probeDs = metadataDs.get();
        if (isPgvectorAvailable(probeDs)) {
            log.info("Vector index: pgvector (PostgreSQL native)");
            validatePgvectorColumnDimensions(probeDs, embeddingProperties.dimensions());
            VectorIndex idx = new PgvectorVectorIndex(documentChunkRepository);
            vectorIndexRef = idx;
            return idx;
        }
        log.info("Vector index: embedded (JVector in-process ANN, {} dimensions)",
                embeddingProperties.dimensions());
        VectorIndex idx = new EmbeddedVectorIndex(documentChunkRepository,
                embeddingProperties.dimensions());
        vectorIndexRef = idx;
        return idx;
    }

    @EventListener(ApplicationReadyEvent.class)
    void initializeEmbeddedIndex(ApplicationReadyEvent event) {
        VectorIndex index = event.getApplicationContext().getBean(VectorIndex.class);
        if (index instanceof EmbeddedVectorIndex embedded) {
            if (tenantProperties.singleTenant()) {
                embedded.initialize();
            } else {
                embedded.initializeEmpty();
                int loaded = 0;
                String previous = TenantContext.get();
                try {
                    for (Tenant tenant : tenantRepository.findAll()) {
                        TenantContext.set(tenant.getId());
                        loaded += embedded.loadChunksFromRepository();
                    }
                } finally {
                    if (previous == null) TenantContext.clear();
                    else TenantContext.set(previous);
                }
                if (loaded > 0) {
                    log.info("Multi-tenant embedded vector index: {} vectors loaded", loaded);
                }
            }
            try {
                MeterRegistry registry = event.getApplicationContext()
                        .getBean(MeterRegistry.class);
                embedded.registerMetrics(registry);
            } catch (Exception e) {
                log.debug("MeterRegistry not available, skipping vector index metrics");
            }
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void reconcileEmbeddedIndex() {
        if (vectorIndexRef instanceof EmbeddedVectorIndex embedded) {
            embedded.reconcileIfDirty();
        }
    }

    @EventListener(ContextClosedEvent.class)
    void shutdownEmbeddedIndex(ContextClosedEvent event) {
        VectorIndex index = event.getApplicationContext().getBean(VectorIndex.class);
        if (index instanceof EmbeddedVectorIndex embedded) {
            embedded.shutdown();
        }
    }

    /**
     * Checks that pgvector column dimensions in both chat_messages and
     * document_chunks match the configured EmbeddingProperties.dimensions().
     * A mismatch means the migration ran with a different dimension than the
     * current config, which will cause insert failures at runtime.
     */
    private static void validatePgvectorColumnDimensions(DataSource dataSource,
                                                          int configuredDimensions) {
        for (String table : new String[]{"document_chunks", "chat_messages"}) {
            try (var conn = dataSource.getConnection();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(
                         "SELECT atttypmod FROM pg_attribute a "
                         + "JOIN pg_class c ON a.attrelid = c.oid "
                         + "WHERE c.relname = '" + table + "' "
                         + "AND a.attname = 'embedding' "
                         + "AND a.atttypmod > 0")) {
                if (rs.next()) {
                    int columnDimensions = rs.getInt(1);
                    if (columnDimensions != configuredDimensions) {
                        throw new IllegalStateException(
                                "pgvector column " + table + ".embedding has "
                                + columnDimensions + " dimensions but "
                                + "nyravio.embedding.dimensions is configured as "
                                + configuredDimensions + ". To fix: either ALTER TABLE "
                                + table + " ALTER COLUMN embedding TYPE vector("
                                + configuredDimensions + ") and re-embed existing data, "
                                + "or set nyravio.embedding.dimensions="
                                + columnDimensions);
                    }
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(
                        "Failed to validate pgvector column dimensions for "
                        + table + ": " + e.getMessage(), e);
            }
        }
    }

    private static boolean isPgvectorAvailable(DataSource dataSource) {
        try (var conn = dataSource.getConnection()) {
            String productName = conn.getMetaData().getDatabaseProductName();
            if (productName == null || !productName.contains("PostgreSQL")) {
                return false;
            }
            try (var stmt = conn.createStatement();
                 var rs = stmt.executeQuery(
                    "SELECT 1 FROM pg_extension WHERE extname = 'vector'")) {
                return rs.next();
            }
        } catch (Exception e) {
            // Connection failure during startup is fatal — if the database is
            // unreachable, silently falling back to the embedded index would
            // mask a configuration error on a production PostgreSQL deployment.
            throw new IllegalStateException(
                    "Failed to detect database capabilities during startup. "
                    + "Ensure the database is running and accessible: "
                    + e.getMessage(), e);
        }
    }
}
