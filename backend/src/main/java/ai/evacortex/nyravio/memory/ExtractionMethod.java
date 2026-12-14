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
 * Immutable record of how a fact entered the system.
 * Set at creation and never changed.
 */
public enum ExtractionMethod {
    /** Extracted by the model's remember tool call during conversation. */
    TOOL_EXTRACTION,
    /** Created directly by the user via management UI or API. */
    USER_DIRECT,
    /** Created via the import workflow. */
    IMPORT,
    /** Created as a supersession correction replacing a predecessor fact. */
    CORRECTION,
    /** Pre-provenance legacy fact. */
    UNKNOWN
}
