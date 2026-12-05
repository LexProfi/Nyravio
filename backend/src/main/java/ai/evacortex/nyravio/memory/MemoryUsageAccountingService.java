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
package ai.evacortex.nyravio.memory;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records confirmed usage of memory facts dispatched to providers.
 *
 * <p>Usage is recorded only after the provider accepts the request (streaming:
 * initial acceptance; non-streaming: non-error HTTP response). Updates are
 * write-behind and async to avoid blocking the dispatch path.
 *
 * <p>Deduplication: the same usage event ({@code requestId + factId + version})
 * is counted at most once. {@code last_accessed_at} monotonically increases —
 * older events do not overwrite newer timestamps. Usage updates do NOT increment
 * the fact version or restore forgotten facts.
 */
@Service
public class MemoryUsageAccountingService {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryUsageAccountingService.class);

    private final UserFactRepository repository;

    /**
     * In-memory dedup set to prevent duplicate usage recording within the
     * same JVM lifetime. Entries are {@code requestId:factId:version}.
     * Bounded by eviction on size (max 100k entries).
     */
    private final Set<String> recentUsageKeys =
            ConcurrentHashMap.newKeySet();

    private static final int MAX_DEDUP_ENTRIES = 100_000;

    public MemoryUsageAccountingService(UserFactRepository repository) {
        this.repository = repository;
    }

    /**
     * A single dispatched fact revision.
     */
    public record FactRevision(String factId, long version) {}

    /**
     * Records usage of dispatched facts after confirmed provider acceptance.
     *
     * @param requestId  unique request identifier for deduplication
     * @param dispatched fact revisions that were included in the provider payload
     */
    @Async
    @Transactional
    public void recordUsage(String requestId, List<FactRevision> dispatched) {
        if (requestId == null || dispatched == null || dispatched.isEmpty()) {
            return;
        }

        Instant now = Instant.now();

        for (FactRevision rev : dispatched) {
            String dedupKey = requestId + ":" + rev.factId() + ":" + rev.version();
            if (!recentUsageKeys.add(dedupKey)) {
                continue;
            }

            try {
                repository.findById(rev.factId()).ifPresent(fact -> {
                    if (fact.isForgotten()) {
                        return;
                    }
                    // Monotonic: only update if our timestamp is newer
                    if (fact.getLastAccessedAt() == null
                            || now.isAfter(fact.getLastAccessedAt())) {
                        fact.setLastAccessedAt(now);
                    }
                    fact.setAccessCount(fact.getAccessCount() + 1);
                    repository.save(fact);
                });
            } catch (Exception e) {
                log.warn("Usage accounting failed for fact {}: {}",
                        rev.factId(), e.getMessage());
            }
        }

        // Bounded eviction
        if (recentUsageKeys.size() > MAX_DEDUP_ENTRIES) {
            recentUsageKeys.clear();
        }
    }

    /**
     * Parses the auxiliary field format "id:version,id:version,..." into
     * FactRevision objects for usage recording.
     */
    public static List<FactRevision> parseDispatchedRevisions(String factIdsField) {
        if (factIdsField == null || factIdsField.isBlank()) {
            return List.of();
        }
        String[] parts = factIdsField.split(",");
        List<FactRevision> revisions = new java.util.ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            int colon = part.lastIndexOf(':');
            if (colon > 0 && colon < part.length() - 1) {
                try {
                    revisions.add(new FactRevision(
                            part.substring(0, colon),
                            Long.parseLong(part.substring(colon + 1))));
                    continue;
                } catch (NumberFormatException ignored) {
                    // fall through
                }
            }
            revisions.add(new FactRevision(part.strip(), -1));
        }
        return revisions;
    }
}
