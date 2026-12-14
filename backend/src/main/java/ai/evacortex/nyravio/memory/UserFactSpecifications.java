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

import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * Composable JPA predicates for user fact queries. All query operations
 * that surface facts to users or models compose these specifications
 * to ensure project authorization is applied before pagination.
 */
public final class UserFactSpecifications {

    private UserFactSpecifications() {}

    /** Base predicate: tenant isolation + user ownership + not forgotten. */
    public static Specification<UserFact> base(String tenantId, String userId) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenantId),
                cb.equal(root.get("userId"), userId),
                cb.equal(root.get("forgotten"), false));
    }

    /** Facts not associated with any project. */
    public static Specification<UserFact> globalScope() {
        return (root, query, cb) -> cb.isNull(root.get("projectId"));
    }

    /** Facts belonging to a specific project. */
    public static Specification<UserFact> projectScope(String projectId) {
        return (root, query, cb) -> cb.equal(root.get("projectId"), projectId);
    }

    /**
     * Project access gate: returns facts that are either global (no project)
     * or belong to one of the accessible projects. When the accessible list
     * is empty, only global facts are returned.
     */
    public static Specification<UserFact> accessibleProjects(
            List<String> accessibleProjectIds) {
        return (root, query, cb) -> {
            if (accessibleProjectIds == null || accessibleProjectIds.isEmpty()) {
                return cb.isNull(root.get("projectId"));
            }
            return cb.or(
                    cb.isNull(root.get("projectId")),
                    root.get("projectId").in(accessibleProjectIds));
        };
    }

    /**
     * Inverse project filter: excludes facts from specific projects.
     * Facts with no project are always included.
     */
    public static Specification<UserFact> excludeProjects(
            List<String> inaccessibleProjectIds) {
        return (root, query, cb) -> {
            if (inaccessibleProjectIds == null || inaccessibleProjectIds.isEmpty()) {
                return cb.conjunction();
            }
            return cb.or(
                    cb.isNull(root.get("projectId")),
                    cb.not(root.get("projectId").in(inaccessibleProjectIds)));
        };
    }

    /** Case-insensitive content search. */
    public static Specification<UserFact> contentSearch(String search) {
        return (root, query, cb) -> cb.like(
                cb.lower(root.get("content")),
                "%" + search.strip().toLowerCase() + "%");
    }

    /** Filter by category. */
    public static Specification<UserFact> category(String category) {
        return (root, query, cb) -> cb.equal(root.get("category"), category);
    }

    /** Filter by source field. */
    public static Specification<UserFact> source(String source) {
        return (root, query, cb) -> cb.equal(root.get("source"), source);
    }
}
