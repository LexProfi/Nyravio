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

import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages embedding vectors for memory facts, enabling semantic similarity retrieval.
 *
 * <p>When an {@link EmbeddingAdapter} is available for a tenant, facts are encoded
 * into dense vectors stored in {@code memory_fact_vectors}. Retrieval computes
 * cosine similarity in-memory (brute-force on the tenant's fact set).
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

    public MemoryVectorService(MemoryFactVectorRepository vectorRepository,
                               EmbeddingAdapterResolver embeddingResolver,
                               UserFactRepository factRepository) {
        this.vectorRepository = vectorRepository;
        this.embeddingResolver = embeddingResolver;
        this.factRepository = factRepository;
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
     * <p>Callers should invoke this after the fact's transaction has committed
     * (e.g. via {@code TransactionSynchronizationManager.registerSynchronization})
     * to ensure the fact is visible to the vector indexing transaction.
     */
    @Transactional
    public void indexFact(UserFact fact) {
        indexFact(fact, -1);
    }

    @Transactional
    public void indexFact(UserFact fact, long expectedVersion) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(fact.getTenantId());
        if (adapterOpt.isEmpty()) {
            return;
        }
        try {
            if (expectedVersion >= 0) {
                Optional<UserFact> current = factRepository.findById(fact.getId());
                if (current.isEmpty() || current.get().getVersion() != expectedVersion) {
                    log.debug("Skipping vector indexing for fact {} — version mismatch "
                            + "(expected={}, current={})", fact.getId(), expectedVersion,
                            current.map(UserFact::getVersion).orElse(-1L));
                    return;
                }
            }
            EmbeddingAdapter adapter = adapterOpt.get();
            float[] vector = adapter.encode(fact.getContent());
            if (vector == null) {
                log.warn("Embedding returned null for fact {}", fact.getId());
                return;
            }
            byte[] bytes = vectorToBytes(vector);
            MemoryFactVector entity = vectorRepository.findById(fact.getId()).orElse(null);
            if (entity != null) {
                entity.setEmbedding(bytes);
                entity.setModelId(adapter.modelId());
                entity.setDimensions(vector.length);
            } else {
                entity = new MemoryFactVector(
                        fact.getId(), fact.getTenantId(), bytes,
                        adapter.modelId(), vector.length);
            }
            vectorRepository.save(entity);
        } catch (Exception e) {
            log.warn("Failed to index fact vector for {}: {}", fact.getId(), e.getMessage());
        }
    }

    /**
     * Encodes and stores embedding vectors for a batch of facts.
     * Skips individual failures.
     */
    @Transactional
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
        List<String> texts = facts.stream().map(UserFact::getContent).toList();

        try {
            List<float[]> vectors = adapter.encodeBatch(texts);
            for (int i = 0; i < facts.size(); i++) {
                float[] vector = vectors.get(i);
                if (vector == null) {
                    continue;
                }
                UserFact fact = facts.get(i);
                byte[] bytes = vectorToBytes(vector);
                MemoryFactVector entity = new MemoryFactVector(
                        fact.getId(), fact.getTenantId(), bytes,
                        adapter.modelId(), vector.length);
                vectorRepository.save(entity);
            }
        } catch (Exception e) {
            log.warn("Batch vector indexing failed for tenant {}: {}",
                    tenantId, e.getMessage());
        }
    }

    /**
     * Finds facts similar to the query text, ranked by cosine similarity.
     *
     * @param tenantId tenant scope
     * @param factIds  candidate fact IDs to search within
     * @param queryText the query to encode and compare
     * @param maxResults maximum results to return
     * @return scored results sorted by descending similarity, empty if adapter unavailable
     */
    @Transactional(readOnly = true)
    public List<ScoredFactId> findSimilar(String tenantId, List<String> factIds,
                                          String queryText, int maxResults) {
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return List.of();
        }

        EmbeddingAdapter adapter = adapterOpt.get();
        float[] queryVector;
        try {
            queryVector = adapter.encode(queryText);
        } catch (Exception e) {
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
            if (!queryModelId.equals(v.getModelId())
                    || v.getDimensions() != queryVector.length) {
                continue;
            }
            float[] factVector = bytesToVector(v.getEmbedding(), v.getDimensions());
            if (factVector == null) {
                continue;
            }
            double similarity = cosineSimilarity(queryVector, factVector);
            results.add(new ScoredFactId(v.getFactId(), similarity));
        }

        results.sort(Comparator.comparingDouble(ScoredFactId::similarity).reversed());
        if (results.size() > maxResults) {
            return results.subList(0, maxResults);
        }
        return results;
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

    /**
     * A fact ID paired with its cosine similarity score.
     */
    public record ScoredFactId(String factId, double similarity) {}

    // ── Vector serialization ────────────────────────────────────────────

    /**
     * Converts a float array to a big-endian byte array (4 bytes per float).
     */
    static byte[] vectorToBytes(float[] vector) {
        ByteBuffer buf = ByteBuffer.allocate(vector.length * Float.BYTES)
                .order(ByteOrder.BIG_ENDIAN);
        for (float v : vector) {
            buf.putFloat(v);
        }
        return buf.array();
    }

    /**
     * Converts a big-endian byte array back to a float array.
     */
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

    /**
     * Cosine similarity between two vectors. Returns 0.0 for mismatched dimensions.
     */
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
