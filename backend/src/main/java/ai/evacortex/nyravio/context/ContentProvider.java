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
package ai.evacortex.nyravio.context;

public interface ContentProvider {

    ContentClass targetClass();

    ContentBlock provide(AssemblyContext context, int budgetTokens);

    /**
     * Lightweight pre-check: returns false when this provider is
     * definitively disabled for the given context (e.g. feature off,
     * no user identity, adapter not configured). Used by demand
     * estimation to exclude providers that will return empty blocks.
     */
    default boolean isApplicable(AssemblyContext context) {
        return true;
    }
}
