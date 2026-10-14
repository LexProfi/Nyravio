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

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class UserRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @BeforeEach
    void setUp() {
        if (tenantRepository.findById("tenant-a").isEmpty()) {
            tenantRepository.save(new Tenant("tenant-a", "Tenant A"));
        }
        if (tenantRepository.findById("tenant-b").isEmpty()) {
            tenantRepository.save(new Tenant("tenant-b", "Tenant B"));
        }
    }

    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
        tenantRepository.deleteById("tenant-a");
        tenantRepository.deleteById("tenant-b");
    }

    @Test
    void findByTenantIdAndEmail() {
        User user = new User("test-tenant", "alice@example.com", "Alice", "$2a$04$hash", Role.USER);
        userRepository.save(user);

        Optional<User> found = userRepository.findByTenantIdAndEmail("test-tenant", "alice@example.com");
        assertThat(found).isPresent();
        assertThat(found.get().getDisplayName()).isEqualTo("Alice");
    }

    @Test
    void findByTenantIdAndEmailNotFoundInOtherTenant() {
        User user = new User("tenant-a", "alice@example.com", "Alice", "$2a$04$hash", Role.USER);
        userRepository.save(user);

        Optional<User> found = userRepository.findByTenantIdAndEmail("tenant-b", "alice@example.com");
        assertThat(found).isEmpty();
    }

    @Test
    void existsByTenantIdReturnsTrueWhenUsersExist() {
        User user = new User("test-tenant", "bob@example.com", "Bob", "$2a$04$hash", Role.ADMIN);
        userRepository.save(user);

        assertThat(userRepository.existsByTenantId("test-tenant")).isTrue();
    }

    @Test
    void existsByTenantIdReturnsFalseWhenEmpty() {
        assertThat(userRepository.existsByTenantId("nonexistent-tenant")).isFalse();
    }

    @Test
    void sameEmailDifferentTenantsAllowed() {
        User user1 = new User("tenant-a", "shared@example.com", "User A", "$2a$04$hash", Role.USER);
        User user2 = new User("tenant-b", "shared@example.com", "User B", "$2a$04$hash", Role.USER);
        userRepository.save(user1);
        userRepository.save(user2);

        assertThat(userRepository.countByTenantId("tenant-a")).isEqualTo(1);
        assertThat(userRepository.countByTenantId("tenant-b")).isEqualTo(1);
    }
}
