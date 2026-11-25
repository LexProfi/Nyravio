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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.corpus")
public record CorpusProperties(
        int maxUserCorpora,
        int maxDocumentsPerCorpus
) {

    static final int DEFAULT_MAX_USER_CORPORA = 50;
    static final int DEFAULT_MAX_DOCUMENTS_PER_CORPUS = 500;

    public CorpusProperties {
        if (maxUserCorpora <= 0) {
            maxUserCorpora = DEFAULT_MAX_USER_CORPORA;
        }
        if (maxDocumentsPerCorpus <= 0) {
            maxDocumentsPerCorpus = DEFAULT_MAX_DOCUMENTS_PER_CORPUS;
        }
    }
}
