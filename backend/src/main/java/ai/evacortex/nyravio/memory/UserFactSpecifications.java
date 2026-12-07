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

import java.util.Collection;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/**
 * Composable JPA Specifications for UserFact queries. All applicable
 * predicates are combined via {@code .and()}, ensuring that filters
 * for scope, search, category, source and authorization act together
 * rather than as mutually exclusive branches.
 */
final class UserFactSpecifications {

    private UserFactSpecifications() {}

    static Specification<UserFact> base(String tenantId, String userId) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenantId),
                cb.equal(root.get("userId"), userId),
                cb.isFalse(root.get("forgotten")));
    }

    static Specification<UserFact> globalScope() {
        return (root, query, cb) -> cb.isNull(root.get("projectId"));
    }

    static Specification<UserFact> projectScope() {
        return (root, query, cb) -> cb.isNotNull(root.get("projectId"));
    }

    static Specification<UserFact> excludeProjects(Collection<String> excludedProjectIds) {
        return (root, query, cb) -> cb.or(
                cb.isNull(root.get("projectId")),
                cb.not(root.get("projectId").in(excludedProjectIds)));
    }

    static Specification<UserFact> contentSearch(String search) {
        String pattern = "%" + escapeLike(search.strip().toLowerCase(Locale.ROOT)) + "%";
        return (root, query, cb) -> cb.like(
                cb.lower(root.get("content")), pattern, '\\');
    }

    static Specification<UserFact> category(String category) {
        return (root, query, cb) -> cb.equal(root.get("category"), category);
    }

    static Specification<UserFact> source(String sourceType) {
        return (root, query, cb) -> cb.equal(root.get("source"), sourceType);
    }

    private static String escapeLike(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
