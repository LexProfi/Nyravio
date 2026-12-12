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

import ai.evacortex.nyravio.embedding.VectorSerializer;
import io.github.jbellis.jvector.graph.GraphIndexBuilder;
import io.github.jbellis.jvector.graph.GraphSearcher;
import io.github.jbellis.jvector.graph.MapRandomAccessVectorValues;
import io.github.jbellis.jvector.graph.SearchResult;
import io.github.jbellis.jvector.util.Bits;
import io.github.jbellis.jvector.vector.VectorSimilarityFunction;
import io.github.jbellis.jvector.vector.VectorizationProvider;
import io.github.jbellis.jvector.vector.types.VectorFloat;
import io.github.jbellis.jvector.vector.types.VectorTypeSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * {@link VectorIndex} implementation using JVector for embedded (H2) mode.
 *
 * <p>Maintains an in-memory graph-based ANN index that is rebuilt from the
 * database on startup. Designed for single-tenant, dev/solo deployments
 * with tens of thousands of chunks.
 *
 * <p>Thread-safe: uses a read-write lock for index rebuild/search
 * coordination, and ConcurrentHashMap for metadata lookups. JVector's
 * {@link GraphIndexBuilder} supports concurrent insertions internally.
 */
class EmbeddedVectorIndex implements VectorIndex {

    private static final Logger log = LoggerFactory.getLogger(EmbeddedVectorIndex.class);

    private static final VectorTypeSupport VTS =
            VectorizationProvider.getInstance().getVectorTypeSupport();

    /** Default max connections (M parameter) for the HNSW-like graph. */
    static final int DEFAULT_MAX_CONNECTIONS = 16;

    /** Beam width (search width) during graph construction. */
    static final int DEFAULT_BEAM_WIDTH = 100;

    /** Over-sample factor: fetch more results than requested, then filter. */
    static final int OVER_SAMPLE_FACTOR = 3;

    /** Page size for loading chunks from the database during initialization. */
    static final int INIT_PAGE_SIZE = 1000;

    private final DocumentChunkRepository documentChunkRepository;
    private final int dimensions;

    private final ConcurrentHashMap<Integer, VectorFloat<?>> vectors = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, ChunkMeta> metaByOrdinal = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> ordinalByChunkId = new ConcurrentHashMap<>();
    private final AtomicInteger nextOrdinal = new AtomicInteger(0);
    private final AtomicInteger deletedNodeCount = new AtomicInteger(0);

    private volatile GraphIndexBuilder graphBuilder;
    private volatile boolean initialized = false;
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    /**
     * Guards full index rebuilds (write) vs searches and incremental updates (read).
     * Incremental add/delete use JVector's internal concurrency; only full
     * rebuilds (startup, future compaction) need the write lock.
     */
    private final ReentrantReadWriteLock indexLock = new ReentrantReadWriteLock();

    record ChunkMeta(String chunkId, String tenantId, String corpusId,
                     String fileId, int chunkIndex, String textContent, String spaceKey) {}

    EmbeddedVectorIndex(DocumentChunkRepository documentChunkRepository,
                        int dimensions) {
        this.documentChunkRepository = documentChunkRepository;
        this.dimensions = dimensions;
    }

    /**
     * Register Micrometer gauges for monitoring index health.
     */
    void registerMetrics(MeterRegistry registry) {
        registry.gauge("nyravio.vector.index.size", this, idx -> idx.size());
        registry.gauge("nyravio.vector.index.deleted", this, idx -> idx.deletedCount());
        registry.gauge("nyravio.vector.index.dimensions", this, idx -> idx.dimensions);
        registry.gauge("nyravio.vector.index.compaction.ratio", this, idx -> {
            int total = idx.nextOrdinal.get();
            return total == 0 ? 0.0 : (double) idx.deletedNodeCount.get() / total;
        });
        registry.gauge("nyravio.vector.index.dirty", this, idx -> idx.dirty.get() ? 1.0 : 0.0);
    }

    /**
     * Build the in-memory index from all document chunks with embeddings.
     * Called once at startup via ApplicationReadyEvent.
     */
    void initialize() {
        indexLock.writeLock().lock();
        try {
            resetGraph();
            int loaded = loadChunksFromRepository();
            initialized = true;
            log.info("Embedded vector index initialized: {} vectors, {} dimensions",
                    loaded, dimensions);
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    /**
     * Prepare an empty graph structure without loading data. Used in
     * multi-tenant mode where chunk loading happens per-tenant.
     */
    void initializeEmpty() {
        indexLock.writeLock().lock();
        try {
            resetGraph();
            initialized = true;
            log.info("Embedded vector index initialized empty ({} dimensions)", dimensions);
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    /**
     * Load chunks from the repository into the existing index (additive).
     * Caller must set appropriate TenantContext before calling. Must be
     * called after {@link #initializeEmpty()} or {@link #initialize()}.
     *
     * @return number of vectors loaded
     */
    int loadChunksFromRepository() {
        int loaded = 0;
        int page = 0;
        while (true) {
            Pageable pageable = PageRequest.of(page, INIT_PAGE_SIZE);
            var chunkPage = documentChunkRepository.findAll(pageable);
            if (chunkPage.isEmpty()) {
                break;
            }

            for (DocumentChunk chunk : chunkPage) {
                if (chunk.getEmbeddingSpaceKey() == null || chunk.getEmbedding() == null || chunk.getEmbedding().isBlank()) {
                    continue;
                }
                float[] vec = VectorSerializer.deserialize(chunk.getEmbedding());
                if (!VectorSerializer.isValid(vec, dimensions)) {
                    continue;
                }
                addToIndex(chunk.getId(), chunk.getTenantId(),
                        chunk.getCorpusId(), chunk.getFileId(),
                        chunk.getChunkIndex(), chunk.getTextContent(), chunk.getEmbeddingSpaceKey(), vec);
                loaded++;
            }

            if (!chunkPage.hasNext()) {
                break;
            }
            page++;
        }
        return loaded;
    }

    private void resetGraph() {
        vectors.clear();
        metaByOrdinal.clear();
        ordinalByChunkId.clear();
        nextOrdinal.set(0);
        deletedNodeCount.set(0);

        MapRandomAccessVectorValues ravv =
                new MapRandomAccessVectorValues(vectors, dimensions);
        graphBuilder = GraphIndexBuilder
                .builder(ravv, VectorSimilarityFunction.COSINE, DEFAULT_MAX_CONNECTIONS)
                .withBeamWidth(DEFAULT_BEAM_WIDTH)
                .withNeighborOverflow(1.2f)
                .withAlpha(1.2f)
                .build();
    }

    @Override
    public List<VectorSearchResult> findSimilar(String tenantId, List<String> corpusIds,
                                                 float[] queryVector, String spaceKey, int maxResults) {
        indexLock.readLock().lock();
        try {
            if (!initialized || metaByOrdinal.isEmpty()) {
                return List.of();
            }
            VectorFloat<?> queryVec = VTS.createFloatVector(queryVector);

            // Build the corpus + tenant filter as a Bits predicate
            Set<String> corpusIdSet = Set.copyOf(corpusIds);
            Bits acceptFilter = ordinal -> {
                ChunkMeta meta = metaByOrdinal.get(ordinal);
                return meta != null
                        && tenantId.equals(meta.tenantId())
                        && corpusIdSet.contains(meta.corpusId())
                        && spaceKey != null && spaceKey.equals(meta.spaceKey());
            };

            // Over-sample to account for corpus filtering
            int searchK = Math.min(maxResults * OVER_SAMPLE_FACTOR,
                    Math.max(maxResults, vectors.size()));

            MapRandomAccessVectorValues ravv =
                    new MapRandomAccessVectorValues(vectors, dimensions);

            SearchResult result = GraphSearcher.search(
                    queryVec, searchK, ravv, VectorSimilarityFunction.COSINE,
                    graphBuilder.getGraph(), acceptFilter);

            // Map JVector results to VectorSearchResult
            List<VectorSearchResult> results = new ArrayList<>();
            for (SearchResult.NodeScore ns : result.getNodes()) {
                ChunkMeta meta = metaByOrdinal.get(ns.node);
                if (meta == null) {
                    continue;
                }
                results.add(new VectorSearchResult(
                        meta.chunkId, meta.fileId, meta.corpusId,
                        meta.chunkIndex, meta.textContent, Math.clamp((double) ns.score, 0, 1)));
            }
            return results.stream().sorted(java.util.Comparator
                    .comparingDouble((VectorSearchResult resultItem) -> resultItem.similarity()).reversed()
                    .thenComparing(VectorSearchResult::fileId)
                    .thenComparingInt(VectorSearchResult::chunkIndex)
                    .thenComparing(VectorSearchResult::chunkId)).limit(maxResults).toList();
        } finally {
            indexLock.readLock().unlock();
        }
    }

    @Override
    public void afterChunksStored(List<DocumentChunk> chunks) {
        // Snapshot the data needed for graph insertion — the entities may be
        // detached or recycled after the transaction boundary.
        record ChunkSnapshot(String id, String tenantId, String corpusId,
                             String fileId, int chunkIndex, String textContent,
                             String spaceKey, float[] vector) {}
        List<ChunkSnapshot> snapshots = new ArrayList<>();
        for (DocumentChunk chunk : chunks) {
            if (chunk.getEmbeddingSpaceKey() == null || chunk.getEmbedding() == null || chunk.getEmbedding().isBlank()) {
                continue;
            }
            float[] vec = VectorSerializer.deserialize(chunk.getEmbedding());
            if (!VectorSerializer.isValid(vec, dimensions)) {
                continue;
            }
            snapshots.add(new ChunkSnapshot(chunk.getId(), chunk.getTenantId(),
                    chunk.getCorpusId(), chunk.getFileId(),
                    chunk.getChunkIndex(), chunk.getTextContent(), chunk.getEmbeddingSpaceKey(), vec));
        }
        if (snapshots.isEmpty()) {
            return;
        }
        runAfterCommit(() -> {
            indexLock.readLock().lock();
            try {
                if (!initialized) return;
                for (ChunkSnapshot snap : snapshots) {
                    if (ordinalByChunkId.containsKey(snap.id())) continue;
                    addToIndex(snap.id(), snap.tenantId(), snap.corpusId(),
                            snap.fileId(), snap.chunkIndex(),
                            snap.textContent(), snap.spaceKey(), snap.vector());
                }
            } finally {
                indexLock.readLock().unlock();
            }
        });
    }

    @Override
    public void afterCorpusChunksDeleted(String corpusId) {
        runAfterCommit(() ->
                removeByPredicate(meta -> meta.corpusId().equals(corpusId)));
    }

    @Override
    public void afterFileChunksDeleted(String fileId) {
        runAfterCommit(() ->
                removeByPredicate(meta -> meta.fileId().equals(fileId)));
    }

    /**
     * If a Spring-managed transaction is active, defers {@code action} to
     * after successful commit. If the transaction rolls back the action is
     * never executed, keeping the in-memory graph consistent with the
     * database. When no transaction is active (startup, tests), runs the
     * action immediately.
     */
    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            try {
                                action.run();
                            } catch (Exception e) {
                                dirty.set(true);
                                log.error("afterCommit vector index mutation failed "
                                        + "— index marked dirty for reconciliation", e);
                            }
                        }
                    });
        } else {
            action.run();
        }
    }

    /** Threshold: compact when deleted count exceeds this fraction of total ordinals. */
    static final double COMPACTION_THRESHOLD = 0.25;

    /**
     * @return current number of active (non-deleted) indexed vectors
     */
    int size() {
        return metaByOrdinal.size();
    }

    /** @return number of deleted-but-not-yet-compacted ordinal slots */
    int deletedCount() {
        return deletedNodeCount.get();
    }

    boolean isInitialized() {
        return initialized;
    }

    boolean isDirty() {
        return dirty.get();
    }

    /**
     * If the index was marked dirty due to a failed afterCommit callback,
     * rebuilds the entire index from the database (the authoritative source
     * of truth). This is idempotent — calling it when not dirty is a no-op.
     */
    void reconcileIfDirty() {
        // Atomically clear before rebuild: any new dirty signals arriving
        // during initialize() will re-set the flag and be picked up on
        // the next scheduled cycle, preventing the lost-update race.
        if (!dirty.compareAndSet(true, false)) return;
        log.info("Vector index marked dirty — reconciling from database");
        try {
            initialize();
            log.info("Vector index reconciliation complete");
        } catch (Exception e) {
            dirty.set(true);
            log.error("Vector index reconciliation failed — will retry on next cycle", e);
        }
    }

    /**
     * Rebuild the graph from surviving in-memory entries, reclaiming memory
     * from deleted vectors and resetting ordinals. Called automatically when
     * deletions exceed {@link #COMPACTION_THRESHOLD} of total ordinals.
     */
    void compact() {
        if (!initialized) {
            return;
        }
        indexLock.writeLock().lock();
        try {
            int before = nextOrdinal.get();
            int active = metaByOrdinal.size();

            // Snapshot surviving entries with their vectors
            record Snapshot(ChunkMeta meta, VectorFloat<?> vector) {}
            List<Snapshot> surviving = new ArrayList<>(active);
            for (var entry : metaByOrdinal.entrySet()) {
                VectorFloat<?> vec = vectors.get(entry.getKey());
                if (vec != null) {
                    surviving.add(new Snapshot(entry.getValue(), vec));
                }
            }

            // Clear all maps
            vectors.clear();
            metaByOrdinal.clear();
            ordinalByChunkId.clear();
            nextOrdinal.set(0);
            deletedNodeCount.set(0);

            // Rebuild with fresh graph
            MapRandomAccessVectorValues ravv =
                    new MapRandomAccessVectorValues(vectors, dimensions);
            graphBuilder = GraphIndexBuilder
                    .builder(ravv, VectorSimilarityFunction.COSINE,
                            DEFAULT_MAX_CONNECTIONS)
                    .withBeamWidth(DEFAULT_BEAM_WIDTH)
                    .withNeighborOverflow(1.2f)
                    .withAlpha(1.2f)
                    .build();

            // Re-insert surviving entries with fresh ordinals
            for (Snapshot snap : surviving) {
                ChunkMeta meta = snap.meta();
                int ordinal = nextOrdinal.getAndIncrement();
                vectors.put(ordinal, snap.vector());
                metaByOrdinal.put(ordinal, meta);
                ordinalByChunkId.put(meta.chunkId(), ordinal);
                graphBuilder.addGraphNode(ordinal, snap.vector());
            }

            log.info("Embedded vector index compacted: {} ordinals -> {} active entries",
                    before, surviving.size());
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    /**
     * Release resources. Called on application shutdown.
     */
    void shutdown() {
        indexLock.writeLock().lock();
        try {
            initialized = false;
            vectors.clear();
            metaByOrdinal.clear();
            ordinalByChunkId.clear();
            deletedNodeCount.set(0);
            graphBuilder = null;
            log.info("Embedded vector index shut down");
        } finally {
            indexLock.writeLock().unlock();
        }
    }

    private void addToIndex(String chunkId, String tenantId, String corpusId,
                            String fileId, int chunkIndex, String textContent,
                            String spaceKey, float[] vec) {
        int ordinal = nextOrdinal.getAndIncrement();
        VectorFloat<?> vf = VTS.createFloatVector(vec);
        vectors.put(ordinal, vf);
        metaByOrdinal.put(ordinal, new ChunkMeta(
                chunkId, tenantId, corpusId, fileId, chunkIndex, textContent, spaceKey));
        ordinalByChunkId.put(chunkId, ordinal);
        graphBuilder.addGraphNode(ordinal, vf);
    }

    /** Minimum total ordinals before compaction can be triggered. */
    static final int COMPACTION_MIN_ORDINALS = 100;

    private void removeByPredicate(Predicate<ChunkMeta> predicate) {
        indexLock.writeLock().lock();
        try {
            if (!initialized) {
                return;
            }
            List<Integer> toRemove = new ArrayList<>();
            metaByOrdinal.forEach((ordinal, meta) -> {
                if (predicate.test(meta)) {
                    toRemove.add(ordinal);
                }
            });
            for (int ordinal : toRemove) {
                ChunkMeta meta = metaByOrdinal.remove(ordinal);
                if (meta != null) {
                    graphBuilder.markNodeDeleted(ordinal);
                    // Vectors are kept in the map — JVector's graph traversal
                    // still references them for scoring intermediate nodes.
                    // They will be cleaned up during compaction.
                    ordinalByChunkId.remove(meta.chunkId());
                    deletedNodeCount.incrementAndGet();
                }
            }
            // Compact under the same write lock to prevent a race window where
            // concurrent afterChunksStored inserts could be lost between unlock
            // and compact's re-lock. ReentrantReadWriteLock allows re-entrant
            // write lock acquisition by the same thread.
            int totalOrdinals = nextOrdinal.get();
            if (totalOrdinals >= COMPACTION_MIN_ORDINALS
                    && (double) deletedNodeCount.get() / totalOrdinals
                            > COMPACTION_THRESHOLD) {
                log.info("Deleted entries exceed {}% threshold, triggering compaction",
                        (int) (COMPACTION_THRESHOLD * 100));
                compact();
            }
        } finally {
            indexLock.writeLock().unlock();
        }
    }
}
