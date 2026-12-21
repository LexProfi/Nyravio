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
import java.util.stream.Collectors;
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
 * into dense vectors stored in {@code memory_fact_vectors}. Retrieval computes
 * cosine similarity in-memory (brute-force on the candidate fact set).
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

    public MemoryVectorService(MemoryFactVectorRepository vectorRepository,
                               EmbeddingAdapterResolver embeddingResolver,
                               UserFactRepository factRepository,
                               AdvisoryLockService advisoryLockService,
                               PlatformTransactionManager txManager) {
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

    /** Request-owned repair leaves error and cancellation handling to the recall loop. */
    void recoverFact(UserFact fact) {
        embeddingResolver.resolve(fact.getTenantId()).ifPresent(adapter -> encodeAndStore(fact, adapter, true));
    }

    private void encodeAndStore(UserFact fact, EmbeddingAdapter adapter, boolean duringRecall) {
        if (duringRecall) {
            PromptPipeline.checkInterrupted();
        }
        float[] vector = adapter.encode(fact.getContent());
        if (duringRecall) {
            PromptPipeline.checkInterrupted();
        }
        if (vector == null) {
            log.warn("Embedding returned null for fact {}", fact.getId());
            return;
        }
        saveVectorInNewTransaction(fact, vectorToBytes(vector), adapter.modelId(), vector.length);
    }

    /**
     * Atomic vector persistence in an independent REQUIRES_NEW transaction
     * via TransactionTemplate (avoids Spring proxy self-invocation).
     * Acquires the mutation advisory lock, rechecks fact version and active
     * state, and saves only if the fact is still current.
     */
    private void saveVectorInNewTransaction(UserFact fact, byte[] embedding, String modelId, int dimensions) {
        String factId = fact.getId();
        String tenantId = fact.getTenantId();
        String userId = fact.getUserId();
        int factVersion = fact.getVersion();
        requiresNewTx.executeWithoutResult(status -> {
            advisoryLockService.acquireLock("memory_mutation", tenantId, userId);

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

        // Save each via the shared transactional path (advisory lock + recheck)
        for (int i = 0; i < facts.size(); i++) {
            float[] vector = vectors.get(i);
            if (vector == null) {
                continue;
            }
            UserFact fact = facts.get(i);
            byte[] bytes = vectorToBytes(vector);
            try {
                saveVectorInNewTransaction(fact, bytes, adapter.modelId(), vector.length);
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
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return List.of();
        }

        EmbeddingAdapter adapter = adapterOpt.get();
        float[] queryVector;
        try {
            PromptPipeline.checkInterrupted();
            queryVector = adapter.encode(queryText);
            PromptPipeline.checkInterrupted();
        } catch (Exception e) {
            PromptPipeline.preserveContextCancellation(e);
            log.warn("Failed to encode query for similarity search: {}", e.getMessage());
            return List.of();
        }
        if (queryVector == null) {
            return List.of();
        }

        List<MemoryFactVector> vectors = vectorRepository.findAllByFactIdIn(factIds);
        if (vectors.isEmpty()) {
            return List.of();
        }

        String queryModelId = adapter.modelId();
        List<ScoredFactId> results = new ArrayList<>(vectors.size());
        for (MemoryFactVector v : vectors) {
            // Skip vectors from incompatible embedding models or dimensions
            if (!queryModelId.equals(v.getModelId())
                    || v.getDimensions() != queryVector.length) {
                continue;
            }
            // Skip vectors with incompatible fact version
            if (expectedVersions != null) {
                Integer expected = expectedVersions.get(v.getFactId());
                if (expected != null && v.getFactVersion() != expected) {
                    continue;
                }
            }
            float[] factVector = bytesToVector(v.getEmbedding(), v.getDimensions());
            if (factVector == null) {
                continue;
            }
            double similarity = cosineSimilarity(queryVector, factVector);
            if (Double.isNaN(similarity) || Double.isInfinite(similarity)) {
                continue;
            }
            results.add(new ScoredFactId(v.getFactId(), similarity));
        }

        results.sort(Comparator.comparingDouble(ScoredFactId::similarity).reversed());
        if (results.size() > maxResults) {
            return results.subList(0, maxResults);
        }
        return results;
    }

    /**
     * Returns fact IDs that need re-indexing based on actual storage state:
     * missing vector, stale version, or incompatible embedding model/dimensions.
     */
    public List<String> findFactIdsNeedingReindex(String tenantId,
                                                   List<String> factIds,
                                                   Map<String, Integer> expectedVersions) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return List.of();
        }
        EmbeddingAdapter adapter = adapterOpt.get();
        List<MemoryFactVector> vectors = vectorRepository.findAllByFactIdIn(factIds);
        Map<String, MemoryFactVector> vectorMap = vectors.stream()
                .collect(Collectors.toMap(MemoryFactVector::getFactId, v -> v,
                        (a, b) -> a));

        List<String> needsReindex = new ArrayList<>();
        for (String factId : factIds) {
            MemoryFactVector v = vectorMap.get(factId);
            if (v == null) {
                needsReindex.add(factId);
            } else if (!adapter.modelId().equals(v.getModelId())
                    || v.getDimensions() != adapter.dimensions()) {
                needsReindex.add(factId);
            } else if (expectedVersions != null) {
                Integer expected = expectedVersions.get(factId);
                if (expected != null && v.getFactVersion() != expected) {
                    needsReindex.add(factId);
                }
            }
        }
        return needsReindex;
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
