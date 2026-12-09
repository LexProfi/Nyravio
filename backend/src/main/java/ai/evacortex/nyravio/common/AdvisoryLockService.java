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
package ai.evacortex.nyravio.common;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AdvisoryLockService {

    private static final Logger log = LoggerFactory.getLogger(AdvisoryLockService.class);

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;

    public AdvisoryLockService(MetadataDataSourceProvider metadataDs) {
        try (var conn = metadataDs.get().getConnection()) {
            this.postgres = "PostgreSQL".equalsIgnoreCase(
                    conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot detect database type for advisory locks", e);
        }
    }

    public void acquireLock(String namespace, String key1) {
        if (!postgres) return;
        long key = computeKey(namespace, key1);
        em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                .setParameter("key", key)
                .getSingleResult();
    }

    public void acquireLock(String namespace, String key1, String key2) {
        if (!postgres) return;
        long key = computeKey(namespace, key1 + "::" + key2);
        em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                .setParameter("key", key)
                .getSingleResult();
    }

    static long computeKey(String namespace, String compositeKey) {
        long h1 = (long) namespace.hashCode();
        long h2 = (long) compositeKey.hashCode();
        return (h1 << 32) | (h2 & 0xFFFFFFFFL);
    }
}
