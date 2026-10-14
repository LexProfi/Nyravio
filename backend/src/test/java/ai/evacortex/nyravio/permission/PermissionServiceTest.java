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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class PermissionServiceTest {

    @Autowired private PermissionService permissionService;
    @Autowired private UserRepository userRepository;
    @Autowired private GroupRepository groupRepository;
    @Autowired private GroupMemberRepository groupMemberRepository;
    @Autowired private PermissionGrantRepository grantRepository;
    @Autowired private PasswordService passwordService;

    private static final String TENANT = "test-tenant";
    private User regularUser;
    private User adminUser;
    private User systemAdmin;

    @BeforeEach
    void setUp() {
        regularUser = new User(TENANT, "user@test.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);

        adminUser = new User(TENANT, "admin@test.com", "Admin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(adminUser);

        systemAdmin = new User(TENANT, "sysadmin@test.com", "SysAdmin",
                passwordService.hash("password123A"), Role.SYSTEM_ADMIN);
        userRepository.save(systemAdmin);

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
    void roleDefaultsForUserContainsOnlyReadModels() {
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).containsExactly(Permission.READ_MODELS);
    }

    @Test
    void roleDefaultsForAdminContainsAllExceptTenantAdmin() {
        Set<Permission> effective = permissionService.getEffective(TENANT, adminUser.getId());
        assertThat(effective)
                .contains(Permission.READ_MODELS, Permission.WRITE_MODELS,
                        Permission.READ_USERS, Permission.MANAGE_USERS,
                        Permission.DELETE_USERS, Permission.MANAGE_GROUPS,
                        Permission.MANAGE_INTEGRATIONS)
                .doesNotContain(Permission.TENANT_ADMIN);
    }

    @Test
    void roleDefaultsForSystemAdminContainsAll() {
        Set<Permission> effective = permissionService.getEffective(TENANT, systemAdmin.getId());
        assertThat(effective).containsExactlyInAnyOrder(Permission.values());
    }

    @Test
    void groupGrantAddsPermission() {
        Group group = new Group(TENANT, "Writers", null, adminUser.getId());
        groupRepository.save(group);

        GroupMember membership = new GroupMember(group.getId(), regularUser.getId());
        groupMemberRepository.save(membership);

        PermissionGrant grant = new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.WRITE_MODELS, GrantType.GRANT);
        grantRepository.save(grant);

        permissionService.invalidate(TENANT, regularUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).contains(Permission.READ_MODELS, Permission.WRITE_MODELS);
    }

    @Test
    void userGrantAddsPermission() {
        PermissionGrant grant = new PermissionGrant(TENANT, GranteeType.USER,
                regularUser.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT);
        grantRepository.save(grant);

        permissionService.invalidate(TENANT, regularUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).contains(Permission.READ_MODELS, Permission.MANAGE_INTEGRATIONS);
    }

    @Test
    void userDenyRemovesPermission() {
        PermissionGrant deny = new PermissionGrant(TENANT, GranteeType.USER,
                adminUser.getId(), Permission.DELETE_USERS, GrantType.DENY);
        grantRepository.save(deny);

        permissionService.invalidate(TENANT, adminUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, adminUser.getId());
        assertThat(effective).doesNotContain(Permission.DELETE_USERS);
        assertThat(effective).contains(Permission.READ_MODELS, Permission.MANAGE_USERS);
    }

    @Test
    void userDenyOverridesGroupGrant() {
        Group group = new Group(TENANT, "FullAccess", null, adminUser.getId());
        groupRepository.save(group);

        groupMemberRepository.save(new GroupMember(group.getId(), regularUser.getId()));

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.WRITE_MODELS, GrantType.GRANT));
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                regularUser.getId(), Permission.WRITE_MODELS, GrantType.DENY));

        permissionService.invalidate(TENANT, regularUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).doesNotContain(Permission.WRITE_MODELS);
    }

    @Test
    void multipleGroupGrantsCombine() {
        Group group1 = new Group(TENANT, "Group1", null, adminUser.getId());
        groupRepository.save(group1);
        Group group2 = new Group(TENANT, "Group2", null, adminUser.getId());
        groupRepository.save(group2);

        groupMemberRepository.save(new GroupMember(group1.getId(), regularUser.getId()));
        groupMemberRepository.save(new GroupMember(group2.getId(), regularUser.getId()));

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group1.getId(), Permission.WRITE_MODELS, GrantType.GRANT));
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group2.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));

        permissionService.invalidate(TENANT, regularUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).contains(Permission.READ_MODELS, Permission.WRITE_MODELS,
                Permission.MANAGE_INTEGRATIONS);
    }

    @Test
    void noGrantsReturnsRoleDefaults() {
        Set<Permission> effective = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(effective).isEqualTo(PermissionService.defaultsForRole(Role.USER));
    }

    @Test
    void nonExistentUserReturnsEmptySet() {
        Set<Permission> effective = permissionService.getEffective(TENANT, "nonexistent");
        assertThat(effective).isEmpty();
    }

    @Test
    void cacheInvalidationForcesReload() {
        Set<Permission> first = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(first).containsExactly(Permission.READ_MODELS);

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.USER,
                regularUser.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        Set<Permission> cached = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(cached).containsExactly(Permission.READ_MODELS);

        permissionService.invalidate(TENANT, regularUser.getId());
        Set<Permission> refreshed = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(refreshed).contains(Permission.READ_MODELS, Permission.WRITE_MODELS);
    }

    @Test
    void groupDenyRemovesRoleDefault() {
        Group group = new Group(TENANT, "Restricted", null, adminUser.getId());
        groupRepository.save(group);
        groupMemberRepository.save(new GroupMember(group.getId(), adminUser.getId()));

        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.MANAGE_GROUPS, GrantType.DENY));

        permissionService.invalidate(TENANT, adminUser.getId());
        Set<Permission> effective = permissionService.getEffective(TENANT, adminUser.getId());
        assertThat(effective).doesNotContain(Permission.MANAGE_GROUPS);
    }

    @Test
    void staticDefaultsForRoleReturnsCorrectSet() {
        assertThat(PermissionService.defaultsForRole(Role.USER))
                .containsExactly(Permission.READ_MODELS);
        assertThat(PermissionService.defaultsForRole(Role.ADMIN))
                .hasSize(7)
                .doesNotContain(Permission.TENANT_ADMIN);
        assertThat(PermissionService.defaultsForRole(Role.SYSTEM_ADMIN))
                .hasSize(Permission.values().length);
    }
}
