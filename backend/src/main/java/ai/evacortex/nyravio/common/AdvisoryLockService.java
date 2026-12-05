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
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AdvisoryLockService {

    private static final Logger log = LoggerFactory.getLogger(AdvisoryLockService.class);

    static final int JVM_LOCK_MAP_HARD_CAP = 10_000;

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;
    private final ConcurrentHashMap<Long, ReentrantLock> jvmLocks = new ConcurrentHashMap<>();

    public AdvisoryLockService(DataSource dataSource) {
        try (var conn = dataSource.getConnection()) {
            this.postgres = "PostgreSQL".equalsIgnoreCase(
                    conn.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot detect database type for advisory locks", e);
        }
    }

    public void acquireLock(String namespace, String key1) {
        long key = computeKey(namespace, key1);
        if (postgres) {
            em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                    .setParameter("key", key)
                    .getSingleResult();
        } else {
            acquireJvmLock(key);
        }
    }

    public void acquireLock(String namespace, String key1, String key2) {
        long key = computeKey(namespace, key1 + "::" + key2);
        if (postgres) {
            em.createNativeQuery("SELECT pg_advisory_xact_lock(:key)")
                    .setParameter("key", key)
                    .getSingleResult();
        } else {
            acquireJvmLock(key);
        }
    }

    private void acquireJvmLock(long key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException(
                    "JVM advisory lock requires an active transaction for release; "
                    + "caller must be @Transactional");
        }

        evictUnheldLocks();

        ReentrantLock lock = jvmLocks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        lock.unlock();
                    }
                });
    }

    private void evictUnheldLocks() {
        if (jvmLocks.size() <= JVM_LOCK_MAP_HARD_CAP) {
            return;
        }
        log.warn("JVM lock map reached hard cap ({}), evicting unheld entries",
                JVM_LOCK_MAP_HARD_CAP);
        Iterator<Map.Entry<Long, ReentrantLock>> it = jvmLocks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, ReentrantLock> entry = it.next();
            if (!entry.getValue().isLocked()) {
                it.remove();
            }
        }
    }

    static long computeKey(String namespace, String compositeKey) {
        long h1 = (long) namespace.hashCode();
        long h2 = (long) compositeKey.hashCode();
        return (h1 << 32) | (h2 & 0xFFFFFFFFL);
    }
}
