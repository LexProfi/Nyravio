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

/**
 * Lightweight response for the knowledge-sources endpoint (spec §3.13).
 * Contains only the fields needed by the chat indicator UI.
 */
public record KnowledgeSourceResponse(
        String id,
        String name,
        CorpusScope scope,
        boolean enabled
) {
    public static KnowledgeSourceResponse from(Corpus corpus) {
        return new KnowledgeSourceResponse(
                corpus.getId(),
                corpus.getName(),
                corpus.getScope(),
                corpus.isEnabled());
    }
}
