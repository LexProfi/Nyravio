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

public enum FileIngestionStatus {
    UPLOADED,
    PROCESSING,
    /** All chunks stored with embeddings — full semantic + keyword search. */
    INDEXED,
    /** Chunks stored but some or all embeddings missing — keyword search only. */
    PARTIALLY_INDEXED,
    FAILED
}
