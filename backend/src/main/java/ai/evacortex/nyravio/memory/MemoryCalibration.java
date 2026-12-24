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
import ai.evacortex.nyravio.embedding.VectorSerializer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** A non-personal reference sample, scoped to the resolved encoder lifecycle. */
final class MemoryCalibration {
    private static final List<String> PROBES = List.of(
            "I bake sourdough bread at home.", "Мой любимый вид спорта — теннис.",
            "I teach geometry to teenagers.", "Я играю на скрипке в оркестре.",
            "My workshop is in Warsaw.", "Предпочитаю получать счета в электронном виде.",
            "I commute by train.", "Я пользуюсь зеркальной камерой.",
            "Какой хлеб я пеку?", "What sport do I enjoy?", "Что я преподаю?",
            "Which instrument do I play?", "Where is my workshop?", "How do I want to receive invoices?",
            "Как добираюсь на работу?", "Какой у меня фотоаппарат?");
    private final Map<EmbeddingAdapter, Double> floors = Collections.synchronizedMap(new WeakHashMap<>());

    record Sample(float[] vector, double background) {}

    Sample encode(EmbeddingAdapter adapter, String query, int batchSize) {
        Double floor = floors.get(adapter);
        if (floor != null || batchSize <= PROBES.size()) {
            return new Sample(adapter.encode(query), floor == null ? 0 : floor);
        }
        // Piggyback on the first batch. Never retain query text or vectors.
        var inputs = new ArrayList<>(PROBES);
        inputs.add(query);
        List<float[]> result;
        try {
            result = adapter.encodeBatch(inputs);
        } catch (RuntimeException error) {
            // A transport that rejects batches can still serve scalar queries
            // on subsequent turns. Never replay the current provider request.
            floors.put(adapter, 0.0);
            throw error;
        }
        if (result.size() != inputs.size()) return new Sample(null, 0);
        double value = estimate(result.subList(0, PROBES.size()), adapter.dimensions());
        floors.put(adapter, value);
        return new Sample(result.getLast(), value);
    }

    static double estimate(List<float[]> probes, int dimensions) {
        if (probes.stream().anyMatch(v -> !VectorSerializer.isValid(v, dimensions))) return 0;
        int half = probes.size() / 2;
        double background = 0;
        int separated = 0;
        for (int i = 0; i < half; i++) {
            for (int j = 0; j < half; j++) {
                if (i != j) background = Math.max(background,
                        MemoryVectorService.cosineSimilarity(probes.get(i), probes.get(j + half)));
            }
        }
        for (int i = 0; i < half; i++) {
            if (MemoryVectorService.cosineSimilarity(probes.get(i), probes.get(i + half)) > background) separated++;
        }
        return separated > half / 2 ? background : 0;
    }
}
