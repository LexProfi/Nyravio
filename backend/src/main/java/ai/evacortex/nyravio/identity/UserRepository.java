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
package ai.evacortex.nyravio.identity;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, String> {

    Optional<User> findByTenantIdAndEmail(String tenantId, String email);

    Optional<User> findByApiKeyHash(String apiKeyHash);

    boolean existsByTenantId(String tenantId);

    long countByTenantId(String tenantId);

    Page<User> findAllByTenantId(String tenantId, Pageable pageable);

    List<User> findAllByTenantId(String tenantId);

    long countByTenantIdAndRole(String tenantId, Role role);
}
