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
 * Operating mode for the knowledge retrieval layer.
 *
 * <ul>
 *   <li>{@link #AUTOMATIC} — pre-retrieve at context assembly (default)
 *   <li>{@link #TOOL} — expose retrieval as a tool only
 *   <li>{@link #BOTH} — pre-retrieve and expose tool
 *   <li>{@link #OFF} — retrieval disabled
 * </ul>
 */
public enum KnowledgeRetrievalMode {
    AUTOMATIC,
    TOOL,
    BOTH,
    OFF;

    public boolean includesAutomaticMode() {
        return this == AUTOMATIC || this == BOTH;
    }

    public boolean includesToolMode() {
        return this == TOOL || this == BOTH;
    }
}
