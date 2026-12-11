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
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
     * <p>Must be called AFTER the fact's transaction has committed.
     * Re-reads the fact to verify version and active state before saving
     * the vector, preventing stale embeddings from reaching retrieval.
     * A stale indexing request (older version) never overwrites a current vector.
     */
    public void indexFact(UserFact fact) {
        // Version/state recheck after caller's transaction committed
        Optional<UserFact> current = factRepository.findById(fact.getId());
        if (current.isEmpty() || current.get().isForgotten()
                || current.get().getVersion() != fact.getVersion()) {
            log.debug("Skipping vector index: fact {} state changed after commit",
                    fact.getId());
            return;
        }

        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(fact.getTenantId());
        if (adapterOpt.isEmpty()) {
            return;
        }
        try {
            EmbeddingAdapter adapter = adapterOpt.get();
            float[] vector = adapter.encode(fact.getContent());
            if (vector == null) {
                log.warn("Embedding returned null for fact {}", fact.getId());
                return;
            }
            byte[] bytes = vectorToBytes(vector);
            MemoryFactVector entity = vectorRepository.findById(fact.getId()).orElse(null);
            if (entity != null) {
                // Stale indexing must not overwrite a newer vector
                if (entity.getFactVersion() > fact.getVersion()) {
                    log.debug("Skipping stale vector index for fact {} (existing v{} > v{})",
                            fact.getId(), entity.getFactVersion(), fact.getVersion());
                    return;
                }
                entity.setEmbedding(bytes);
                entity.setModelId(adapter.modelId());
                entity.setDimensions(vector.length);
                entity.setFactVersion(fact.getVersion());
            } else {
                entity = new MemoryFactVector(
                        fact.getId(), fact.getTenantId(), bytes,
                        adapter.modelId(), vector.length,
                        fact.getVersion());
            }
            vectorRepository.save(entity);
        } catch (Exception e) {
            log.warn("Failed to index fact vector for {}: {}", fact.getId(), e.getMessage());
        }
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
        // Re-read facts to verify version and active state after commit
        List<String> ids = facts.stream().map(UserFact::getId).toList();
        Map<String, UserFact> currentById = factRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(UserFact::getId, f -> f));
        List<UserFact> validFacts = new ArrayList<>();
        for (UserFact f : facts) {
            UserFact cur = currentById.get(f.getId());
            if (cur != null && !cur.isForgotten()
                    && cur.getVersion() == f.getVersion()) {
                validFacts.add(cur);
            }
        }
        if (validFacts.isEmpty()) {
            return;
        }
        String tenantId = validFacts.getFirst().getTenantId();
        Optional<EmbeddingAdapter> adapterOpt = embeddingResolver.resolve(tenantId);
        if (adapterOpt.isEmpty()) {
            return;
        }
        EmbeddingAdapter adapter = adapterOpt.get();
        List<String> texts = validFacts.stream().map(UserFact::getContent).toList();

        try {
            List<float[]> vectors = adapter.encodeBatch(texts);
            for (int i = 0; i < validFacts.size(); i++) {
                float[] vector = vectors.get(i);
                if (vector == null) {
                    continue;
                }
                UserFact fact = validFacts.get(i);
                byte[] bytes = vectorToBytes(vector);
                // Check for stale overwrite in batch path
                MemoryFactVector existing = vectorRepository.findById(fact.getId()).orElse(null);
                if (existing != null && existing.getFactVersion() > fact.getVersion()) {
                    continue;
                }
                MemoryFactVector entity = new MemoryFactVector(
                        fact.getId(), fact.getTenantId(), bytes,
                        adapter.modelId(), vector.length,
                        fact.getVersion());
                vectorRepository.save(entity);
            }
        } catch (Exception e) {
            log.warn("Batch vector indexing failed for tenant {}: {}",
                    tenantId, e.getMessage());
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
