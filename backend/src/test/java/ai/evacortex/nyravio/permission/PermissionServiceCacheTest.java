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
package ai.evacortex.nyravio.permission;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.group.Group;
import ai.evacortex.nyravio.group.GroupMember;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.group.GroupRepository;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class PermissionServiceCacheTest {

    @Autowired private PermissionService permissionService;
    @Autowired private UserRepository userRepository;
    @Autowired private GroupRepository groupRepository;
    @Autowired private GroupMemberRepository groupMemberRepository;
    @Autowired private PermissionGrantRepository grantRepository;
    @Autowired private PasswordService passwordService;

    private static final String TENANT = "test-tenant";
    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = new User(TENANT, "cachetest@test.com", "CacheUser",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(testUser);
        permissionService.invalidateAll();
    }

    @AfterEach
    void tearDown() {
        grantRepository.deleteAll();
        groupMemberRepository.deleteAll();
        groupRepository.deleteAll();
        userRepository.deleteAll();
        permissionService.invalidateAll();
    }

    @Test
    void cachedResultReturnedWithoutRequery() {
        Set<Permission> first = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(first).containsExactly(Permission.READ_MODELS);

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        Set<Permission> second = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(second).containsExactly(Permission.READ_MODELS);
    }

    @Test
    void invalidateForcesFreshResolution() {
        permissionService.getEffective(TENANT, testUser.getId());

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        permissionService.invalidate(TENANT, testUser.getId());
        Set<Permission> refreshed = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(refreshed).contains(Permission.READ_MODELS, Permission.WRITE_MODELS);
    }

    @Test
    void invalidateAllClearsEntireCache() {
        User user2 = new User(TENANT, "cache2@test.com", "User2",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(user2);

        permissionService.getEffective(TENANT, testUser.getId());
        permissionService.getEffective(TENANT, user2.getId());

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                user2.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));

        permissionService.invalidateAll();

        assertThat(permissionService.getEffective(TENANT, testUser.getId()))
                .contains(Permission.WRITE_MODELS);
        assertThat(permissionService.getEffective(TENANT, user2.getId()))
                .contains(Permission.MANAGE_INTEGRATIONS);
    }

    @Test
    void separateTenantsCachedIndependently() {
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                testUser.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));

        Set<Permission> tenant1 = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(tenant1).contains(Permission.READ_MODELS, Permission.MANAGE_INTEGRATIONS);

        Set<Permission> otherTenant = permissionService.getEffective("other-tenant", testUser.getId());
        assertThat(otherTenant).containsExactly(Permission.READ_MODELS);
        assertThat(otherTenant).doesNotContain(Permission.MANAGE_INTEGRATIONS);
    }

    @Test
    void concurrentAccessDoesNotCorruptCache() throws Exception {
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        AtomicInteger errors = new AtomicInteger(0);

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    Set<Permission> result = permissionService.getEffective(TENANT, testUser.getId());
                    if (!result.contains(Permission.READ_MODELS) || result.size() != 1) {
                        errors.incrementAndGet();
                    }
                } catch (Exception e) {
                    errors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        executor.shutdown();
        assertThat(errors.get()).isZero();
    }

    @Test
    void groupGrantReflectedAfterCacheInvalidation() {
        User admin = new User(TENANT, "cacheadmin@test.com", "Admin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(admin);

        Group group = new Group(TENANT, "CacheGroup", null, admin.getId());
        groupRepository.save(group);
        groupMemberRepository.save(new GroupMember(group.getId(), testUser.getId()));

        permissionService.getEffective(TENANT, testUser.getId());

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));

        Set<Permission> cached = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(cached).doesNotContain(Permission.MANAGE_INTEGRATIONS);

        permissionService.invalidate(TENANT, testUser.getId());
        Set<Permission> fresh = permissionService.getEffective(TENANT, testUser.getId());
        assertThat(fresh).contains(Permission.MANAGE_INTEGRATIONS);
    }
}
