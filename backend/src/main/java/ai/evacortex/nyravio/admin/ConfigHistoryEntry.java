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
package ai.evacortex.nyravio.admin;

import java.time.Instant;

/**
 * Read-only projection of an audit log entry scoped to a single
 * configuration key, returned from the config history endpoint.
 */
public record ConfigHistoryEntry(
        String action,
        String actorId,
        Instant timestamp,
        String details, String actorName
) {}
