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

import java.time.Instant;

public record CorpusBindingResponse(
        String id,
        String projectId,
        String corpusId,
        String createdBy,
        Instant createdAt,
        boolean projectUse,
        String name,
        CorpusScope scope,
        boolean owned
) {

    public static CorpusBindingResponse from(CorpusBinding binding) {
        return from(binding, null, null);
    }

    static CorpusBindingResponse from(CorpusBinding binding, Corpus source, String reader) {
        return new CorpusBindingResponse(
                binding.getId(),
                binding.getProjectId(),
                binding.getCorpusId(),
                binding.getCreatedBy(),
                binding.getCreatedAt(),
                binding.getGrantedBy() != null && source != null && binding.getGrantedBy().equals(source.getOwnerId()),
                source == null ? null : source.getName(),
                source == null ? null : source.getScope(),
                source != null && reader.equals(source.getOwnerId())
        );
    }
}
