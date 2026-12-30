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

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Unified corpus access policy — single source of truth for all
 * corpus authorization decisions across management API and retrieval paths.
 *
 * <p>Three concern levels:
 * <ul>
 *   <li>{@link #canRead} — management API read (listing, viewing details).
 *       Includes admin override for PROJECT_PRIVATE.</li>
 *   <li>{@link #canWrite} — mutation operations (edit, delete, file management).</li>
 *   <li>{@link #canSearchInScope} — retrieval scope inclusion.
 *       Context-based (project or global), no admin override — admin's
 *       retrieval scope is determined by the active project context,
 *       not by role.</li>
 * </ul>
 */
@Component
public class CorpusAccessPolicy {

    private final ProjectAccessPolicy projectAccessPolicy;

    public CorpusAccessPolicy(ProjectAccessPolicy projectAccessPolicy) {
        this.projectAccessPolicy = projectAccessPolicy;
    }

    /**
     * Can the user read this corpus through the management API?
     * Admins can read PROJECT_PRIVATE corpora regardless of membership.
     */
    public boolean canRead(Corpus corpus, String userId, Role role) {
        return switch (corpus.getScope()) {
            case TENANT_SHARED -> true;
            case USER_PRIVATE -> userId != null && userId.equals(corpus.getOwnerId());
            case PROJECT_PRIVATE -> {
                boolean isAdmin = role == Role.ADMIN || role == Role.SYSTEM_ADMIN;
                yield corpus.getProjectId() != null && (isAdmin || projectAccessPolicy.canAccess(
                        corpus.getTenantId(), userId, corpus.getProjectId()));
            }
        };
    }

    /**
     * Can the user mutate this corpus (edit, delete, manage files)?
     */
    public boolean canWrite(Corpus corpus, String userId, Role role) {
        return switch (corpus.getScope()) {
            case TENANT_SHARED -> role == Role.ADMIN || role == Role.SYSTEM_ADMIN;
            case USER_PRIVATE -> userId != null && userId.equals(corpus.getOwnerId());
            case PROJECT_PRIVATE -> projectAccessPolicy.canAccess(
                    corpus.getTenantId(), userId, corpus.getProjectId());
        };
    }

    /**
     * Should this corpus be included in the user's retrieval scope?
     * Uses the active scope context (project or global) rather than role.
     */
    public boolean canSearchInScope(Corpus corpus, String userId, String projectId) {
        return switch (corpus.getScope()) {
            case TENANT_SHARED -> true;
            case USER_PRIVATE -> projectId == null && userId != null && userId.equals(corpus.getOwnerId());
            case PROJECT_PRIVATE -> projectId != null
                    && projectId.equals(corpus.getProjectId());
        };
    }

    /** The destination has already been checked. A binding is never itself a grant. */
    Set<String> eligibleBindings(String tenant, String reader, String destination,
                                 List<CorpusBinding> bindings, Collection<Corpus> sources) {
        Map<String, CorpusBinding> byId = bindings.stream()
                .filter(b -> tenant.equals(b.getTenantId()) && destination.equals(b.getProjectId()))
                .collect(Collectors.toMap(CorpusBinding::getCorpusId, b -> b));
        var candidates = sources.stream().filter(c -> tenant.equals(c.getTenantId()) && c.isEnabled()
                && byId.containsKey(c.getId())).toList();
        var checks = new java.util.HashMap<String, ProjectAccessPolicy.ProjectGrant>();
        for (Corpus c : candidates) {
            if (c.getScope() == CorpusScope.PROJECT_PRIVATE && c.getProjectId() != null) {
                checks.put(c.getId(), new ProjectAccessPolicy.ProjectGrant(c.getProjectId(), reader));
            } else if (c.getScope() == CorpusScope.USER_PRIVATE && c.getOwnerId() != null
                    && !c.getOwnerId().equals(reader)
                    && c.getOwnerId().equals(byId.get(c.getId()).getGrantedBy())) {
                checks.put(c.getId(), new ProjectAccessPolicy.ProjectGrant(destination, c.getOwnerId()));
            }
        }
        var permitted = checks.isEmpty() ? Set.of() : projectAccessPolicy.filterAccessible(
                tenant, checks.values().stream().distinct().toList());
        return candidates.stream().filter(c -> c.getScope() == CorpusScope.TENANT_SHARED
                        || c.getScope() == CorpusScope.USER_PRIVATE && reader.equals(c.getOwnerId())
                        || checks.containsKey(c.getId()) && permitted.contains(checks.get(c.getId())))
                .map(Corpus::getId).collect(Collectors.toSet());
    }
}
