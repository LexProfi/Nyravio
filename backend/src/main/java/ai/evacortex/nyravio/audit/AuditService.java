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
package ai.evacortex.nyravio.audit;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Asynchronous audit recording and bounded reads of persisted history.
 *
 * <p>Entries are enqueued into a bounded {@link LinkedBlockingQueue} and
 * drained by a single virtual-thread worker. Recording never blocks or
 * fails the caller — queue overflow and persistence errors are silently
 * counted and logged.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final int QUEUE_CAPACITY = 1024;
    private static final long DRAIN_TIMEOUT_SECONDS = 5;

    private final AuditRepository repository;
    private final LinkedBlockingQueue<AuditEntry> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong droppedCount = new AtomicLong();

    private volatile boolean running;
    private Thread worker;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    @PostConstruct
    void start() {
        running = true;
        worker = Thread.ofVirtual().name("audit-worker").start(this::drain);
    }

    @PreDestroy
    void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(TimeUnit.SECONDS.toMillis(DRAIN_TIMEOUT_SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // Flush remaining entries
        AuditEntry entry;
        while ((entry = queue.poll()) != null) {
            persistSafe(entry);
        }
    }

    /**
     * Records an audit entry asynchronously. Never throws.
     * If the queue is full, the entry is dropped and the drop counter incremented.
     */
    public void record(AuditEntry entry) {
        try {
            entry.setContentHash(computeHash(entry));
            if (!queue.offer(entry)) {
                long dropped = droppedCount.incrementAndGet();
                log.warn("Audit queue full — entry dropped (total dropped: {})", dropped);
            }
        } catch (Exception ex) {
            log.error("Failed to enqueue audit entry", ex);
        }
    }

    /** Persist mandatory administrative history in the caller's transaction. */
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordRequired(AuditEntry entry) {
        entry.setContentHash(computeHash(entry));
        repository.save(entry);
    }

    public long getDroppedCount() {
        return droppedCount.get();
    }

    // visible for testing
    int queueSize() {
        return queue.size();
    }

    private void drain() {
        while (running) {
            try {
                AuditEntry entry = queue.poll(1, TimeUnit.SECONDS);
                if (entry != null) {
                    persistSafe(entry);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void persistSafe(AuditEntry entry) {
        // The virtual-thread worker and @PreDestroy flush have no ambient
        // TenantContext — install the entry's tenant for DataSource routing
        // and restore the previous state afterward.
        String prevTenant = TenantContext.get();
        try {
            String tenantId = entry.getTenantId();
            if (tenantId != null) {
                TenantContext.set(tenantId);
            }
            repository.save(entry);
        } catch (Exception ex) {
            log.error("Failed to persist audit entry [action={}, resource={}]",
                    entry.getAction(), entry.getResourceType(), ex);
        } finally {
            if (prevTenant != null) {
                TenantContext.set(prevTenant);
            } else if (TenantContext.get() != null) {
                TenantContext.clear();
            }
        }
    }

    static String computeHash(AuditEntry entry) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            addField(digest, entry.getTenantId());
            addField(digest, entry.getActorId());
            addField(digest, entry.getAction() != null ? entry.getAction().name() : null);
            addField(digest, entry.getResourceType() != null ? entry.getResourceType().name() : null);
            addField(digest, entry.getResourceId());
            addField(digest, entry.getDetails());
            addField(digest, entry.getSourceAddress());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private static void addField(MessageDigest digest, String value) {
        if (value != null) {
            digest.update(value.getBytes(StandardCharsets.UTF_8));
        }
        digest.update((byte) 0); // field separator
    }

    public List<AuditEntry> recentHistory(String tenantId, AuditResourceType resourceType, String resourceId) {
        return repository.findByTenantIdAndResourceTypeAndResourceIdOrderByCreatedAtDesc(
                tenantId, resourceType, resourceId, PageRequest.of(0, 200));
    }
}
