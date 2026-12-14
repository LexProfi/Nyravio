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

/**
 * Immutable origin of the information in a fact: who stated it.
 * Set at creation and never changed.
 */
public enum OriginAuthor {
    /** The user stated the information directly. */
    USER,
    /** The assistant inferred or restated the information. */
    ASSISTANT,
    /** Pre-provenance legacy fact — no retroactive inference attempted. */
    UNKNOWN
}
