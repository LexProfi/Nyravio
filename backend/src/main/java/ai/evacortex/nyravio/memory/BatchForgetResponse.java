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

import java.util.Map;

/**
 * Response body for the batch forget endpoint, providing per-entry outcomes.
 *
 * @param forgotten  number of facts actually forgotten in this call
 * @param total      total number of IDs submitted
 * @param outcomes   per-entry outcome: FORGOTTEN, ALREADY_FORGOTTEN, or NOT_FOUND
 */
public record BatchForgetResponse(
        int forgotten,
        int total,
        Map<String, String> outcomes
) {}
