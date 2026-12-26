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

import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.llm.PromptPipeline;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Manages embedding vectors for memory facts, enabling semantic similarity retrieval.
 *
 * <p>When an {@link EmbeddingAdapter} is available for a tenant, facts are encoded
 * into dense vectors stored in {@code memory_fact_vectors}. Native recall uses
 * pgvector. The explicit ID search also works on databases without the extension.
 *
 * <p>When no adapter is available, all operations degrade gracefully —
 * callers fall back to keyword-based scoring.
 */
@Service
public class MemoryVectorService {

    private static final Logger log = LoggerFactory.getLogger(MemoryVectorService.class);

    private final MemoryFactVectorRepository vectorRepository;
    private final EmbeddingAdapterResolver embeddingResolver;
    private final UserFactRepository factRepository;
    private final AdvisoryLockService advisoryLockService;
    private final TransactionTemplate requiresNewTx;
    private final Executor executor;
    private final long queryTimeoutNanos;
    private record Job(String tenant, String owner, String id, int version, String space, int dimensions) {}
    private final Set<Job> pending = ConcurrentHashMap.newKeySet();

    public MemoryVectorService(MemoryFactVectorRepository vectorRepository,
                               EmbeddingAdapterResolver embeddingResolver,
                               UserFactRepository factRepository,
                               AdvisoryLockService advisoryLockService,
                               PlatformTransactionManager txManager,
                               @Qualifier("memoryIndexExecutor") Executor executor,
                               @org.springframework.beans.factory.annotation.Value(
                                       "${nyravio.memory.query-timeout:5s}") java.time.Duration queryTimeout) {
        if (!queryTimeout.isPositive()) throw new IllegalArgumentException("Memory query timeout must be positive");
        this.queryTimeoutNanos = queryTimeout.toNanos();
        this.executor = executor;
        this.vectorRepository = vectorRepository;
        this.embeddingResolver = embeddingResolver;
        this.factRepository = factRepository;
        this.advisoryLockService = advisoryLockService;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Whether vector retrieval is available for the given tenant.
     */
    public boolean isAvailable(String tenantId) {
        return embeddingResolver.resolve(tenantId).isPresent();
    }

    /**
     * Encodes and stores an embedding vector for the given fact.
     * No-op if no embedding adapter is configured.
     *
     * <p>Must be called AFTER the fact's transaction has committed.
     * Encoding runs outside any transaction. The resulting vector is
     * persisted in an independent short transaction under the mutation
     * advisory lock, with a fresh version and active-state recheck to
     * eliminate the check-then-save race.
     */
    public void indexFact(UserFact fact) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(fact.getTenantId());
        if (adapterOpt.isEmpty()) {
            return;
        }

        try {
            encodeAndStore(fact, adapterOpt.get(), false);
        } catch (Exception e) {
            // Independent post-commit indexing cannot cancel the completed mutation.
            log.warn("Failed to index fact {}: {}", fact.getId(), e.getMessage());
        }
    }

    private static String space(EmbeddingAdapter adapter) {
        String revision = adapter.compatibilityKey();
        return revision == null ? adapter.modelId() : revision;
    }

    // Pending jobs contain identifiers only. A saturated executor leaves missing rows
    // eligible for a later recall, without retrying or blocking the caller.
    void schedule(List<UserFact> facts) {
        if (facts.isEmpty()) return;
        try {
            var adapter = embeddingResolver.resolve(facts.getFirst().getTenantId()).orElse(null);
            if (adapter == null) return;
            for (int i = 0; i < facts.size(); i += 32) {
                List<Job> jobs = new ArrayList<>();
                for (var f : facts.subList(i, Math.min(i + 32, facts.size()))) {
                    Job job = new Job(f.getTenantId(), f.getUserId(), f.getId(), f.getVersion(),
                            space(adapter), adapter.dimensions());
                    if (pending.add(job)) jobs.add(job);
                }
                if (jobs.isEmpty()) continue;
                try {
                    executor.execute(() -> {
                        try {
                            repair(jobs);
                        } catch (RuntimeException failure) {
                            PromptPipeline.preserveContextCancellation(failure);
                            log.warn("Memory indexing failed ({})", failure.getClass().getSimpleName());
                        } finally {
                            jobs.forEach(pending::remove);
                        }
                    });
                } catch (RuntimeException rejected) {
                    jobs.forEach(pending::remove);
                    throw rejected;
                }
            }
        } catch (RuntimeException failure) {
            PromptPipeline.preserveContextCancellation(failure);
            log.warn("Memory indexing deferred ({})", failure.getClass().getSimpleName());
        }
    }

    private void repair(List<Job> jobs) {
        var first = jobs.getFirst();
        var adapter = embeddingResolver.resolve(first.tenant()).orElse(null);
        if (adapter == null || !first.space().equals(space(adapter))
                || first.dimensions() != adapter.dimensions()) return;
        List<UserFact> current = factRepository.findAllByIdInAndTenantIdAndUserIdAndForgottenFalse(
                jobs.stream().map(Job::id).toList(), first.tenant(), first.owner());
        var byId = current.stream().collect(java.util.stream.Collectors.toMap(UserFact::getId, f -> f));
        var valid = jobs.stream().map(job -> {
            var f = byId.get(job.id());
            return f != null && !f.isForgotten() && job.version() == f.getVersion()
                    && job.tenant().equals(f.getTenantId()) && job.owner().equals(f.getUserId()) ? f : null;
        }).filter(java.util.Objects::nonNull).toList();
        PromptPipeline.checkInterrupted();
        if (valid.isEmpty()) return;
        try {
            if (valid.size() == 1 && valid.getFirst().getExtractionMethod() != ExtractionMethod.IMPORT) {
                encodeAndStore(valid.getFirst(), adapter, true);
            } else {
                indexBatch(valid, adapter);
            }
        } finally {
            // Advance completed attempts, including failed batches. Queued or
            // interrupted work retains its place and never starts a transaction here.
            if (!Thread.currentThread().isInterrupted()) {
                requiresNewTx.executeWithoutResult(status -> factRepository.markIndexAttempt(
                        first.tenant(), first.owner(), valid.stream().map(UserFact::getId).toList()));
            }
        }
    }

    private void encodeAndStore(UserFact fact, EmbeddingAdapter adapter, boolean duringRecall) {
        if (duringRecall) {
            PromptPipeline.checkInterrupted();
        }
        float[] vector = adapter.encode(fact.getContent());
        if (duringRecall) {
            PromptPipeline.checkInterrupted();
        }
        if (!VectorSerializer.isValid(vector, adapter.dimensions())) {
            log.warn("Skipping invalid memory embedding");
            return;
        }
        saveVectorInNewTransaction(fact, vector, space(adapter));
    }

    /**
     * Atomic vector persistence in an independent REQUIRES_NEW transaction
     * via TransactionTemplate (avoids Spring proxy self-invocation).
     * Acquires the mutation advisory lock, rechecks fact version and active
     * state, and saves only if the fact is still current.
     */
    private void saveVectorInNewTransaction(UserFact fact, float[] embedding, String modelId) {
        int dimensions = embedding.length;
        String factId = fact.getId();
        String tenantId = fact.getTenantId();
        String userId = fact.getUserId();
        int factVersion = fact.getVersion();
        requiresNewTx.executeWithoutResult(status -> {
            advisoryLockService.acquireLock("memory_mutation", tenantId, userId);
            var active = embeddingResolver.resolve(tenantId).orElse(null);
            if (active == null || !modelId.equals(space(active)) || dimensions != active.dimensions()) return;

            // Project deletion spans users and cannot rely on the per-user advisory lock.
            // Hold the project fact stable from this recheck until its vector commits.
            Optional<UserFact> current = fact.getProjectId() == null
                    ? factRepository.findById(factId)
                    : factRepository.findForPublicationByIdAndTenantIdAndUserId(factId, tenantId, userId);
            if (current.isEmpty() || current.get().isForgotten()
                    || current.get().getVersion() != factVersion) {
                return;
            }

            MemoryFactVector entity = vectorRepository.findById(factId).orElse(null);
            if (entity != null) {
                if (entity.getFactVersion() > factVersion) {
                    return;
                }
                entity.setEmbedding(embedding);
                entity.setModelId(modelId);
                entity.setDimensions(dimensions);
                entity.setFactVersion(factVersion);
            } else {
                entity = new MemoryFactVector(factId, tenantId, embedding,
                        modelId, dimensions, factVersion);
            }
            vectorRepository.save(entity);
        });
    }

    /**
     * Encodes and stores embedding vectors for a batch of facts.
     * Re-reads facts to verify version and active state. Skips invalid entries.
     *
     * <p>Must be called AFTER the facts' transaction has committed.
     */
    public void indexFactsBatch(List<UserFact> facts) {
        if (facts == null || facts.isEmpty()) {
            return;
        }
        String tenantId = facts.getFirst().getTenantId();
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return;
        }
        EmbeddingAdapter adapter = adapterOpt.get();

        indexBatch(facts, adapter);
    }

    private void indexBatch(List<UserFact> facts, EmbeddingAdapter adapter) {
        String tenantId = facts.getFirst().getTenantId();
        // Encode all outside transaction
        List<String> texts = facts.stream().map(UserFact::getContent).toList();
        List<float[]> vectors;
        try {
            vectors = adapter.encodeBatch(texts);
        } catch (Exception e) {
            log.warn("Batch vector encoding failed for tenant {}: {}",
                    tenantId, e.getMessage());
            return;
        }

        PromptPipeline.checkInterrupted();
        if (vectors == null || vectors.size() != facts.size()) return;
        // Save each via the shared transactional path (advisory lock + recheck)
        for (int i = 0; i < facts.size(); i++) {
            float[] vector = vectors.get(i);
            if (!VectorSerializer.isValid(vector, adapter.dimensions())) {
                continue;
            }
            UserFact fact = facts.get(i);
            try {
                saveVectorInNewTransaction(fact, vector, space(adapter));
            } catch (Exception e) {
                log.warn("Batch vector save failed for fact {}: {}",
                        fact.getId(), e.getMessage());
            }
        }
    }

    /**
     * Finds facts similar to the query text, ranked by cosine similarity.
     * Delegates to the version-aware overload with no version filtering.
     */
    public List<ScoredFactId> findSimilar(String tenantId, List<String> factIds,
                                          String queryText, int maxResults) {
        return findSimilar(tenantId, factIds, null, queryText, maxResults);
    }

    /**
     * Finds facts similar to the query text, ranked by cosine similarity.
     * Excludes vectors whose stored version does not match the expected version.
     *
     * @param tenantId         tenant scope
     * @param factIds          candidate fact IDs to search within
     * @param expectedVersions expected fact versions; vectors with mismatched version are excluded.
     *                         Pass null to skip version filtering.
     * @param queryText        the query to encode and compare
     * @param maxResults       maximum results to return
     * @return scored results sorted by descending similarity, empty if adapter unavailable
     */
    public List<ScoredFactId> findSimilar(String tenantId, List<String> factIds,
                                          Map<String, Integer> expectedVersions,
                                          String queryText, int maxResults) {
        return search(tenantId, factIds, expectedVersions, queryText, maxResults).hits();
    }

    record Search(List<ScoredFactId> hits, List<String> missing, Encoding encoding) {
        Search(List<ScoredFactId> hits, List<String> missing) {
            this(hits, missing, Encoding.SUCCESS);
        }

        static final Search EMPTY = new Search(List.of(), List.of(), Encoding.NOT_REQUIRED);
    }

    record QueryVector(Encoding outcome, String space, float[] values) {
        static QueryVector skipped(Encoding outcome) {
            return new QueryVector(outcome, null, null);
        }
    }

    public enum Encoding { NOT_REQUIRED, NOT_CONFIGURED, UNAVAILABLE, TIMEOUT, INVALID, SUCCESS, CANCELLED }

    QueryVector encodeQuery(String tenant, String query) {
        long start = System.nanoTime();
        var outcome = Encoding.UNAVAILABLE;
        try {
            PromptPipeline.checkInterrupted();
            var adapter = embeddingResolver.resolve(tenant).orElse(null);
            if (adapter == null) {
                outcome = Encoding.NOT_CONFIGURED;
                return QueryVector.skipped(outcome);
            }
            PromptPipeline.checkInterrupted();
            // Bound the optional query independently of bulk indexing and its retry budget.
            long deadline = start + queryTimeoutNanos;
            var vector = adapter.encode(query, deadline, ignored -> {});
            if (deadline - System.nanoTime() <= 0) {
                outcome = Encoding.TIMEOUT;
                return QueryVector.skipped(outcome);
            }
            PromptPipeline.checkInterrupted();
            if (!VectorSerializer.isValid(vector, adapter.dimensions())) {
                outcome = Encoding.INVALID;
                return QueryVector.skipped(outcome);
            }
            outcome = Encoding.SUCCESS;
            return new QueryVector(outcome, space(adapter), vector);
        } catch (ai.evacortex.nyravio.embedding.EmbeddingException.InvalidResponse
                 | tools.jackson.core.JacksonException malformed) {
            outcome = Encoding.INVALID;
            return QueryVector.skipped(outcome);
        } catch (RuntimeException failure) {
            outcome = Encoding.CANCELLED;
            boolean timedOut = PromptPipeline.preserveContextCancellation(failure);
            outcome = timedOut || System.nanoTime() - start >= queryTimeoutNanos
                    ? Encoding.TIMEOUT : Encoding.UNAVAILABLE;
            log.warn("Memory query encoding unavailable ({})", failure.getClass().getSimpleName());
            return QueryVector.skipped(outcome);
        } finally {
            log.debug("Memory query encoding outcome={} durationMs={}", outcome, (System.nanoTime() - start) / 1_000_000);
        }
    }

    Search search(String tenantId, List<String> factIds, Map<String, Integer> versions, String query, int limit) {
        try {
            if (factIds.isEmpty() || limit <= 0) return Search.EMPTY;
            var encoded = encodeQuery(tenantId, query);
            if (encoded.outcome() != Encoding.SUCCESS) {
                return new Search(List.of(), List.of(), encoded.outcome());
            }
            var vector = encoded.values();
            String space = encoded.space();
            var missing = new LinkedHashSet<>(factIds);
            var results = new ArrayList<ScoredFactId>();
            // For installations without pgvector, bound the working set
            // per read and derive repair candidates from the same snapshot.
            int batch = Math.max(1, Math.min(1024, 1048576 / Math.max(1, vector.length)));
            for (int i = 0; i < factIds.size(); i += batch) {
                PromptPipeline.checkInterrupted();
                var ids = factIds.subList(i, Math.min(factIds.size(), i + batch));
                for (var row : vectorRepository.findAllByFactIdIn(ids)) {
                    String id = row.getFactId();
                    if (!tenantId.equals(row.getTenantId()) || !space.equals(row.getModelId())
                            || row.getDimensions() != vector.length
                            || (versions != null && !Integer.valueOf(row.getFactVersion()).equals(versions.get(id)))) continue;
                    var stored = row.vector();
                    if (stored == null || stored.length != vector.length) continue;
                    double similarity = cosineSimilarity(vector, stored);
                    if (Double.isFinite(similarity) && missing.remove(id)) {
                        results.add(new ScoredFactId(id, similarity));
                    }
                }
            }
            results.sort(Comparator.comparingDouble(ScoredFactId::similarity).reversed()
                    .thenComparing(ScoredFactId::factId));
            return new Search(List.copyOf(results.subList(0, Math.min(limit, results.size()))),
                    missing.stream().limit(5).toList());
        } catch (RuntimeException failure) {
            PromptPipeline.preserveContextCancellation(failure);
            log.warn("Semantic recall unavailable ({})", failure.getClass().getSimpleName());
            return new Search(List.of(), List.of(), Encoding.UNAVAILABLE);
        }
    }

    /**
     * Removes the vector entry for a forgotten/deleted fact.
     */
    @Transactional
    public void removeFact(String factId) {
        try {
            vectorRepository.deleteByFactId(factId);
        } catch (Exception e) {
            log.warn("Failed to remove vector for fact {}: {}", factId, e.getMessage());
        }
    }

    public record ScoredFactId(String factId, double similarity) {}

    // ── Vector serialization ────────────────────────────────────────────

    static byte[] vectorToBytes(float[] vector) {
        ByteBuffer buf = ByteBuffer.allocate(vector.length * Float.BYTES)
                .order(ByteOrder.BIG_ENDIAN);
        for (float v : vector) {
            buf.putFloat(v);
        }
        return buf.array();
    }

    static float[] bytesToVector(byte[] bytes, int dimensions) {
        if (bytes == null || bytes.length != dimensions * Float.BYTES) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            vector[i] = buf.getFloat();
        }
        return vector;
    }

    static double cosineSimilarity(float[] a, float[] b) {
        if (a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0, normA = 0.0, normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom == 0.0) {
            return 0.0;
        }
        return dot / denom;
    }
}
