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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AdvisoryLockService {

    @PersistenceContext
    private EntityManager em;

    private final boolean postgres;
    private final KeyedLocks jvmLocks = new KeyedLocks();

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

        KeyedLocks.Entry entry = jvmLocks.retain(key);
        entry.lock.lock();
        boolean registered = false;
        try {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            jvmLocks.release(key, entry);
                        }
                    });
            registered = true;
        } finally {
            if (!registered) {
                jvmLocks.release(key, entry);
            }
        }
    }

    /**
     * A key remains registered while any thread owns or is about to acquire
     * its lock. Reference changes are serialized by the map per key.
     * Idle entries are removed, not evicted based on lock state.
     */
    static final class KeyedLocks {
        static final class Entry {
            final ReentrantLock lock = new ReentrantLock();
            private int references;
        }

        private final ConcurrentHashMap<Long, Entry> entries = new ConcurrentHashMap<>();

        Entry retain(long key) {
            return entries.compute(key, (ignored, current) -> {
                Entry entry = current == null ? new Entry() : current;
                entry.references++;
                return entry;
            });
        }

        void release(long key, Entry entry) {
            entry.lock.unlock();
            entries.compute(key, (ignored, current) -> {
                if (current != entry || entry.references <= 0) {
                    throw new IllegalStateException("Invalid advisory lock reference");
                }
                return --entry.references == 0 ? null : entry;
            });
        }
    }

    static long computeKey(String namespace, String compositeKey) {
        long h1 = (long) namespace.hashCode();
        long h2 = (long) compositeKey.hashCode();
        return (h1 << 32) | (h2 & 0xFFFFFFFFL);
    }
}
