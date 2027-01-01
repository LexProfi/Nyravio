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
package ai.evacortex.nyravio.websearch;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Owned by one completion only. Never serialized with the answer. */
public final class WebSearchTurn {
    private WebSearchConfig bound;
    private final Map<String, CompletableFuture<List<WebSearchResult>>> queries = new HashMap<>();
    private final Map<String, CompletableFuture<Void>> predecessors = new HashMap<>();
    private final Map<String, CompletableFuture<Void>> finished = new HashMap<>();

    public synchronized boolean bind(WebSearchConfig config) {
        if (bound == null) bound = config;
        return accepts(config);
    }

    public synchronized boolean accepts(WebSearchConfig config) {
        return config.usable() && config.equals(bound);
    }

    // Network calls may finish in any order. Allocate citation numbers in model order.
    public synchronized void order(List<String> ids) {
        predecessors.clear();
        finished.clear();
        CompletableFuture<Void> previous = CompletableFuture.completedFuture(null);
        for (String id : ids) {
            if (finished.containsKey(id)) continue;
            predecessors.put(id, previous);
            previous = new CompletableFuture<>();
            finished.put(id, previous);
        }
    }

    public void complete(String id) {
        CompletableFuture<Void> gate;
        synchronized (this) { gate = finished.get(id); }
        if (gate != null) gate.complete(null);
    }

    synchronized <T> CompletableFuture<T> inOrder(String id, Supplier<T> action) {
        return predecessors.getOrDefault(id, CompletableFuture.completedFuture(null))
                .thenApply(ignored -> action.get());
    }

    CompletableFuture<List<WebSearchResult>> once(String query, Supplier<List<WebSearchResult>> work) {
        var mine = new CompletableFuture<List<WebSearchResult>>();
        synchronized (this) {
            var current = queries.get(query);
            if (current != null) return current;
            if (queries.size() >= 32) throw new SearchFailure(SearchFailure.Kind.POLICY);
            queries.put(query, mine);
        }
        try {
            mine.complete(work.get());
        } catch (RuntimeException failure) {
            mine.completeExceptionally(failure);
        }
        return mine;
    }
}
