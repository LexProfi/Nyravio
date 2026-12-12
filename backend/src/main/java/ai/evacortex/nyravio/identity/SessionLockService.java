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
package ai.evacortex.nyravio.identity;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Provides PostgreSQL advisory-lock-based coordination for mutating session
 * operations on a per-(userId, tenantId) basis.  All session-mutating methods
 * (create, rotate, revoke, revoke-all) must acquire this lock within their
 * {@code @Transactional} scope to prevent races between concurrent operations
 * on the same user's sessions.
 *
 * <p>On H2 (used in tests) advisory locks are unavailable; the lock call
 * degrades to a no-op because H2 test transactions are single-threaded.
 */
@Service
public class SessionLockService {

    private static final Logger log = LoggerFactory.getLogger(SessionLockService.class);

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;

    public SessionLockService(MetadataDataSourceProvider metadataDs) {
        try (var conn = metadataDs.get().getConnection()) {
            this.postgres = "PostgreSQL".equalsIgnoreCase(
                    conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot detect database type for session advisory locks", e);
        }
        log.info("Session advisory lock dialect: {}", postgres ? "PostgreSQL" : "H2 (no-op)");
    }

    /**
     * Acquire a transaction-scoped advisory lock keyed on (userId, tenantId).
     * The lock is automatically released when the enclosing transaction commits
     * or rolls back.  Must be called inside an active {@code @Transactional}.
     */
    public void acquireUserSessionLock(String userId, String tenantId) {
        if (!postgres) {
            return;
        }
        long key = computeLockKey(userId, tenantId);
        em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                .setParameter("key", key)
                .getSingleResult();
    }

    /**
     * Deterministic lock key from userId and tenantId.  Uses a mixing function
     * to reduce collision probability in PostgreSQL's global advisory-lock
     * namespace.
     */
    static long computeLockKey(String userId, String tenantId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(userId.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0); // separator prevents concatenation collisions
            md.update(tenantId.getBytes(StandardCharsets.UTF_8));
            byte[] hash = md.digest();
            return ByteBuffer.wrap(hash, 0, 8).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
