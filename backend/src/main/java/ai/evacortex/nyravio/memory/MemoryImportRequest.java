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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record MemoryImportRequest(
        int version,
        String tenantId,
        List<MemoryExportEntry> facts
) {
    // Jackson's default integer coercion would accept a fractional version such as 1.5 as version 1.
    @JsonCreator
    static MemoryImportRequest fromJson(@JsonProperty("version") JsonNode version,
                                        @JsonProperty("tenantId") String tenantId,
                                        @JsonProperty("facts") List<MemoryExportEntry> facts) {
        if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()) {
            throw new IllegalArgumentException("Memory format version must be an integer");
        }
        return new MemoryImportRequest(version.intValue(), tenantId, facts);
    }
}
