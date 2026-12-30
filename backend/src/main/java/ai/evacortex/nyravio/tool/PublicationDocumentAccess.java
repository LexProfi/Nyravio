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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.chat.PublicationAccess;
import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.corpus.DocumentCitationService;
import ai.evacortex.nyravio.llm.ResponseProvenance;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
final class PublicationDocumentAccess implements PublicationAccess {
    private final DocumentCitationService documents;
    private final ObjectMapper mapper;

    PublicationDocumentAccess(DocumentCitationService documents, ObjectMapper mapper) {
        this.documents = documents;
        this.mapper = mapper;
    }

    @Override
    public List<Document> dependencies(String metadata, String project) {
        if (!mapper.readTree(metadata).path("privateReferences").has("documents")) return List.of();
        var refs = mapper.treeToValue(mapper.readTree(metadata).get("privateReferences"),
                ResponseProvenance.References.class);
        if (refs == null || !refs.dependencies().isEmpty() && !Objects.equals(project, refs.project()))
            throw new ThreadNotFoundException();
        return refs.dependencies().stream().map(d -> new Document(d.chunk(), d.version(), d.length())).toList();
    }

    @Override
    public boolean permitted(String tenant, String owner, String project, List<Document> dependencies) {
        var refs = dependencies.stream().map(d -> new ResponseProvenance.Document(
                d.chunk(), d.version(), d.length(), List.of(), false)).toList();
        return documents.sources(tenant, owner, project, refs, true).size() == refs.size();
    }
}
