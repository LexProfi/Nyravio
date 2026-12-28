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
package ai.evacortex.nyravio.model;

/** Working limits for a normal interactive request without an explicit output override. */
public interface ModelCapacity {
    int effectiveWindow(int registeredWindow);
    int automaticMaximum(int registeredWindow, Integer outputCeiling);
    int generationTarget();
    int automaticReserve(int window, Integer outputCeiling);
}
