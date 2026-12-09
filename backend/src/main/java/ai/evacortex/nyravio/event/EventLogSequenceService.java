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
package ai.evacortex.nyravio.event;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Allocates monotonically increasing, tenant-scoped sequence numbers for the
 * durable event log. Uses INSERT ON CONFLICT DO UPDATE on PostgreSQL and
 * MERGE on H2 for atomic allocation without external locking.
 */
@Service
public class EventLogSequenceService {

    private static final Logger log = LoggerFactory.getLogger(EventLogSequenceService.class);

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;

    public EventLogSequenceService(MetadataDataSourceProvider metadataDs) {
        try (var conn = metadataDs.get().getConnection()) {
            this.postgres = "PostgreSQL".equalsIgnoreCase(
                    conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot detect database type for event log sequences", e);
        }
        log.info("Event log sequence dialect: {}", postgres ? "PostgreSQL" : "H2");
    }

    /**
     * Atomically allocate the next sequence number for the given tenant.
     * Must be called within an active transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long nextSequence(String tenantId) {
        if (postgres) {
            return nextSequencePostgres(tenantId);
        }
        return nextSequenceH2(tenantId);
    }

    /**
     * Returns the current latest committed sequence for a tenant (read-only).
     * Returns 0 if no events have been published for this tenant.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public long currentSequence(String tenantId) {
        var result = em.createNativeQuery(
                        "SELECT next_sequence - 1 FROM event_log_sequences "
                                + "WHERE tenant_id = :tenantId")
                .setParameter("tenantId", tenantId)
                .getResultList();
        if (result.isEmpty()) {
            return 0;
        }
        return ((Number) result.getFirst()).longValue();
    }

    private long nextSequencePostgres(String tenantId) {
        Object result = em.createNativeQuery(
                        "INSERT INTO event_log_sequences (tenant_id, next_sequence) "
                                + "VALUES (:tenantId, 2) "
                                + "ON CONFLICT (tenant_id) DO UPDATE "
                                + "SET next_sequence = event_log_sequences.next_sequence + 1 "
                                + "RETURNING next_sequence - 1")
                .setParameter("tenantId", tenantId)
                .getSingleResult();
        return ((Number) result).longValue();
    }

    @SuppressWarnings("unchecked")
    private long nextSequenceH2(String tenantId) {
        var existing = em.createNativeQuery(
                        "SELECT next_sequence FROM event_log_sequences "
                                + "WHERE tenant_id = :tenantId FOR UPDATE")
                .setParameter("tenantId", tenantId)
                .getResultList();

        if (existing.isEmpty()) {
            em.createNativeQuery(
                            "INSERT INTO event_log_sequences (tenant_id, next_sequence) "
                                    + "VALUES (:tenantId, 2)")
                    .setParameter("tenantId", tenantId)
                    .executeUpdate();
            return 1L;
        }

        em.createNativeQuery(
                        "UPDATE event_log_sequences SET next_sequence = next_sequence + 1 "
                                + "WHERE tenant_id = :tenantId")
                .setParameter("tenantId", tenantId)
                .executeUpdate();
        Object result = em.createNativeQuery(
                        "SELECT next_sequence - 1 FROM event_log_sequences "
                                + "WHERE tenant_id = :tenantId")
                .setParameter("tenantId", tenantId)
                .getSingleResult();
        return ((Number) result).longValue();
    }
}
