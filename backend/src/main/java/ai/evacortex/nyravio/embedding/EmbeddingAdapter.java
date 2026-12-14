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
package ai.evacortex.nyravio.embedding;

import java.util.List;

/**
 * Converts natural-language text into dense vector representations
 * suitable for cosine similarity search.
 *
 * <p>Wraps any embedding API that accepts text and returns a
 * fixed-dimension float vector (e.g. OpenAI embeddings endpoint).
 * The adapter is tenant-unaware — embedding is a pure function of text.
 */
public interface EmbeddingAdapter {

    /**
     * Encode a single text into an embedding vector.
     *
     * @param text the text to encode
     * @return the embedding vector
     * @throws EmbeddingException if the encoding fails
     */
    float[] encode(String text);

    /**
     * Encode a batch of texts into embedding vectors.
     *
     * <p>Returns a list of the same size as the input. Entries are
     * {@code null} for individual texts that failed to encode.
     *
     * @param texts the texts to encode
     * @return list of embedding vectors (nullable entries for failures)
     * @throws EmbeddingException if the entire batch call fails
     */
    List<float[]> encodeBatch(List<String> texts);

    /**
     * @return the dimensionality of the vectors produced by this adapter
     */
    int dimensions();

    /**
     * @return the model identifier used by this adapter for encoding
     */
    String modelId();

    default String spaceRevision() {
        return null;
    }

    default float[] encode(String text, long deadlineNanos, java.util.function.Consumer<Runnable> onCancel) {
        if (Thread.currentThread().isInterrupted() || deadlineNanos - System.nanoTime() <= 0) {
            throw new EmbeddingException("Embedding cancelled or expired");
        }
        return encode(text);
    }

    default String compatibilityKey() {
        String model = modelId();
        String revision = spaceRevision();
        int size = dimensions();
        if (model == null || model.isBlank() || revision == null || revision.isBlank() || size <= 0) {
            return null;
        }
        // Bump the profile when the adapter changes how it produces vectors.
        String identity = getClass().getName() + ":1:" + size + ":" + model.length() + ":" + model + revision;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
