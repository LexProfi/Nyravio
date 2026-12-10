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
 * Classifies how a new remember assertion relates to an existing fact.
 * The model supplies this signal explicitly; the server never infers it
 * from content similarity alone.
 */
public enum FactRelation {
    /** New fact is independent of any existing fact. Stored as new. */
    INDEPENDENT,
    /** New fact is equivalent to an existing fact. No-op if match found. */
    EQUIVALENT,
    /** New fact supersedes (corrects) an existing fact. Atomic replacement. */
    SUPERSEDES
}
